package io.github.atengk.solid;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.github.atengk.boot.core.context.TenantContextHolder;
import io.github.atengk.boot.core.context.UserContextHolder;
import io.github.atengk.boot.mybatisplus.context.DataPermissionContextHolder;
import io.github.atengk.solid.common.spi.pay.PayChannelType;
import io.github.atengk.solid.common.spi.pay.PayGatewayService;
import io.github.atengk.solid.common.spi.pay.PayRefundCommand;
import io.github.atengk.solid.common.spi.pay.PayTradeScene;
import io.github.atengk.solid.common.spi.pay.PayUnifiedOrderCommand;
import io.github.atengk.solid.common.spi.pay.PayUnifiedOrderResult;
import io.github.atengk.solid.ext.pay.enums.ExtPayResultCode;
import io.github.atengk.solid.ext.pay.support.MockPayChannelExecutor;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.slf4j.MDC;
import org.springframework.boot.builder.SpringApplicationBuilder;
import org.springframework.context.ConfigurableApplicationContext;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;

import java.io.ByteArrayOutputStream;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.time.LocalDate;
import java.util.HashMap;
import java.util.Map;
import java.util.zip.GZIPOutputStream;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.multipart;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * {@code ext-pay} H2 MySQL/PostgreSQL 双库三源流式对账与 5 类差异复核补账/核销集成测试。
 *
 * @author Ateng
 * @since 2026-12-17
 */
class ExtPayReconcileIntegrationTest {

    private static final String ADMIN_TOKEN_HEADER = "satoken-admin";

    @AfterEach
    void clearContexts() {
        TenantContextHolder.clear();
        UserContextHolder.clear();
        DataPermissionContextHolder.clear();
        MDC.clear();
    }

    @ParameterizedTest(name = "三源对账双库模式：{0}")
    @ValueSource(strings = {"MySQL", "PostgreSQL"})
    @DisplayName("完整覆盖 5 类差异检出、实时复核补账 AUTO_FIXED、人工核销与重复拦截 126022、CSV/GZIP/ZIP 上传及不可变重跑")
    void shouldRunThreeSourceReconcileAndHandleDiffs(String mode) throws Exception {
        String dbUrl = "jdbc:h2:mem:ext_pay_rec_" + mode + "_" + System.nanoTime()
                + ";MODE=" + mode + ";DATABASE_TO_LOWER=TRUE;DB_CLOSE_DELAY=-1";
        try (ConfigurableApplicationContext ctx = startContext(dbUrl)) {
            MockMvc mockMvc = Spec4TestFixtures.buildMockMvc(ctx);
            ObjectMapper mapper = ctx.getBean(ObjectMapper.class);
            PayGatewayService gateway = ctx.getBean(PayGatewayService.class);
            MockPayChannelExecutor mockExecutor = ctx.getBean(MockPayChannelExecutor.class);
            JdbcTemplate jdbc = ctx.getBean(JdbcTemplate.class);
            String token = Spec4TestFixtures.loginAsSuperAdmin(mockMvc, mapper);

            String mockSecret = "reconcile-mock-secret-0123456789abc";
            MvcResult mchRes = mockMvc.perform(post("/admin/ext/pay/merchants")
                            .header(ADMIN_TOKEN_HEADER, token)
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(mapper.writeValueAsString(Map.of(
                                    "merchantName", "对账测试MOCK商户",
                                    "merchantCode", "mock-rec",
                                    "channelType", "MOCK",
                                    "isDefault", true,
                                    "enabled", true,
                                    "secretConfig", Map.of("mockSecret", mockSecret)
                            ))))
                    .andExpect(status().isOk())
                    .andReturn();
            JsonNode mchData = mapper.readTree(mchRes.getResponse().getContentAsString()).path("data");
            long merchantId = mchData.path("id").asLong();
            String notifyUrl = mchData.path("notifyUrl").asText();
            String notifyToken = notifyUrl.substring(notifyUrl.lastIndexOf('/') + 1);
            String billDate = LocalDate.now().toString();

            // 1. 准备 2 笔已付成功单 + 1 笔退款单 + 1 笔 WAITING 待补账单
            PayUnifiedOrderResult o1 = gateway.unifiedPay(new PayUnifiedOrderCommand(
                    0L, PayChannelType.MOCK, PayTradeScene.NATIVE, "mock-rec", "ORDER", "REC_1",
                    null, "对账单1", null, new BigDecimal("10.00"), null, null, null, null, null, 30));
            PayUnifiedOrderResult o2 = gateway.unifiedPay(new PayUnifiedOrderCommand(
                    0L, PayChannelType.MOCK, PayTradeScene.NATIVE, "mock-rec", "ORDER", "REC_2",
                    null, "对账单2", null, new BigDecimal("20.00"), null, null, null, null, null, 30));
            PayUnifiedOrderResult oWait = gateway.unifiedPay(new PayUnifiedOrderCommand(
                    0L, PayChannelType.MOCK, PayTradeScene.NATIVE, "mock-rec", "ORDER", "REC_WAIT",
                    null, "漏单待补", null, new BigDecimal("5.00"), null, null, null, null, null, 30));

            sendMockPaidNotify(mockMvc, mapper, mockExecutor, notifyToken, mockSecret, o1.payOrderNo(), new BigDecimal("10.00"));
            sendMockPaidNotify(mockMvc, mapper, mockExecutor, notifyToken, mockSecret, o2.payOrderNo(), new BigDecimal("20.00"));
            gateway.refund(new PayRefundCommand(0L, o2.payOrderNo(), "REF_REC_1", new BigDecimal("3.00"), "对账退款测试"));

            // 2. 触发 MOCK_GENERATE 并注入全部 5 类差异
            MvcResult triggerRes = mockMvc.perform(post("/admin/ext/pay/reconcile/batches/trigger")
                            .header(ADMIN_TOKEN_HEADER, token)
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(mapper.writeValueAsString(Map.of(
                                    "merchantId", merchantId,
                                    "billDate", billDate,
                                    "billType", "ALL",
                                    "injectChannelOnly", true,
                                    "injectDropLocal", true,
                                    "injectAmountMismatch", true,
                                    "injectStatusMismatch", true,
                                    "injectRefundMismatch", true
                            ))))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.code").value(200))
                    .andExpect(jsonPath("$.data.status").value("HAS_DIFF"))
                    .andExpect(jsonPath("$.data.latest").value(true))
                    .andReturn();
            long batch1Id = mapper.readTree(triggerRes.getResponse().getContentAsString())
                    .path("data").path("id").asLong();

            MvcResult diffRes = mockMvc.perform(get("/admin/ext/pay/reconcile/diffs/page")
                            .header(ADMIN_TOKEN_HEADER, token)
                            .param("batchId", String.valueOf(batch1Id))
                            .param("size", "50"))
                    .andExpect(status().isOk())
                    .andReturn();
            JsonNode diffRecords = mapper.readTree(diffRes.getResponse().getContentAsString())
                    .path("data").path("records");
            Map<String, Long> diffIdByType = new HashMap<>();
            for (JsonNode d : diffRecords) {
                diffIdByType.put(d.path("diffType").asText(), d.path("id").asLong());
            }
            assertThat(diffIdByType.keySet()).containsExactlyInAnyOrder(
                    "CHANNEL_ONLY", "LOCAL_ONLY", "AMOUNT_MISMATCH", "STATUS_MISMATCH", "REFUND_MISMATCH"
            );

            // 3. STATUS_MISMATCH 一键实时复核自动补账 -> AUTO_FIXED，并把 oWait 补推进 SUCCESS
            mockMvc.perform(post("/admin/ext/pay/reconcile/diffs/{id}/sync-fix", diffIdByType.get("STATUS_MISMATCH"))
                            .header(ADMIN_TOKEN_HEADER, token))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.code").value(200))
                    .andExpect(jsonPath("$.data.handleStatus").value("AUTO_FIXED"));
            assertThat(jdbc.queryForObject("SELECT status FROM ext_pay_order WHERE pay_order_no = ?",
                    String.class, oWait.payOrderNo())).isEqualTo("SUCCESS");

            // 4. 人工核销 CHANNEL_ONLY -> HANDLED；重复处置必须抛 126022
            long chOnlyId = diffIdByType.get("CHANNEL_ONLY");
            mockMvc.perform(post("/admin/ext/pay/reconcile/diffs/{id}/handle", chOnlyId)
                            .header(ADMIN_TOKEN_HEADER, token)
                            .contentType(MediaType.APPLICATION_JSON)
                            .content("{\"handleStatus\":\"HANDLED\",\"handleRemark\":\"人工核销确认\"}"))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.data.handleStatus").value("HANDLED"));
            mockMvc.perform(post("/admin/ext/pay/reconcile/diffs/{id}/handle", chOnlyId)
                            .header(ADMIN_TOKEN_HEADER, token)
                            .contentType(MediaType.APPLICATION_JSON)
                            .content("{\"handleStatus\":\"IGNORED\",\"handleRemark\":\"重复提交测试\"}"))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.code").value(ExtPayResultCode.PAY_RECONCILE_DIFF_ALREADY_HANDLED.getCode()));

            // 5. 停用商户后历史对账重跑仍正常放行，且旧批次仅 is_latest 翻 0 保留历史
            mockMvc.perform(put("/admin/ext/pay/merchants/{id}/status", merchantId)
                            .header(ADMIN_TOKEN_HEADER, token)
                            .contentType(MediaType.APPLICATION_JSON)
                            .content("{\"enabled\":false}"))
                    .andExpect(status().isOk());

            mockMvc.perform(post("/admin/ext/pay/reconcile/batches/trigger")
                            .header(ADMIN_TOKEN_HEADER, token)
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(mapper.writeValueAsString(Map.of(
                                    "merchantId", merchantId,
                                    "billDate", billDate,
                                    "billType", "ALL"
                            ))))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.data.status").value("MATCHED"))
                    .andExpect(jsonPath("$.data.latest").value(true));
            assertThat(jdbc.queryForObject("SELECT is_latest FROM ext_pay_reconcile_batch WHERE id = ?",
                    Integer.class, batch1Id)).isZero();

            // 6. 上传非法后缀拦截 126021，合法 CSV / GZIP / ZIP 上传解析成功
            MockMultipartFile badFile = new MockMultipartFile("file", "bill.txt", "text/plain",
                    "bad".getBytes(StandardCharsets.UTF_8));
            mockMvc.perform(multipart("/admin/ext/pay/reconcile/batches/upload")
                            .file(badFile)
                            .header(ADMIN_TOKEN_HEADER, token)
                            .param("merchantId", String.valueOf(merchantId))
                            .param("billDate", billDate))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.code").value(ExtPayResultCode.PAY_RECONCILE_FILE_INVALID.getCode()));

            String csvText = "交易时间,交易订单号,商户订单号,商户退款单号,refund_id,交易类型,交易状态,订单金额,应结订单金额,退款金额,手续费,商品名称\n"
                    + billDate + " 12:00:00,MOCK_TX_EXT,PO_UPLOAD_ONLY,,,MOCK,SUCCESS,5.00,5.00,0.00,0.00,上传测试\n";
            byte[] csvBytes = csvText.getBytes(StandardCharsets.UTF_8);

            MockMultipartFile csvFile = new MockMultipartFile("file", "bill.csv", "text/csv", csvBytes);
            mockMvc.perform(multipart("/admin/ext/pay/reconcile/batches/upload")
                            .file(csvFile)
                            .header(ADMIN_TOKEN_HEADER, token)
                            .param("merchantId", String.valueOf(merchantId))
                            .param("billDate", billDate))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.data.sourceMode").value("MANUAL_UPLOAD"))
                    .andExpect(jsonPath("$.data.status").value("HAS_DIFF"));

            ByteArrayOutputStream gzOut = new ByteArrayOutputStream();
            try (GZIPOutputStream gz = new GZIPOutputStream(gzOut)) {
                gz.write(csvBytes);
            }
            mockMvc.perform(multipart("/admin/ext/pay/reconcile/batches/upload")
                            .file(new MockMultipartFile("file", "bill.csv.gz", "application/gzip", gzOut.toByteArray()))
                            .header(ADMIN_TOKEN_HEADER, token)
                            .param("merchantId", String.valueOf(merchantId))
                            .param("billDate", billDate))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.data.sourceMode").value("MANUAL_UPLOAD"));

            ByteArrayOutputStream zipOut = new ByteArrayOutputStream();
            try (ZipOutputStream zip = new ZipOutputStream(zipOut, StandardCharsets.UTF_8)) {
                zip.putNextEntry(new ZipEntry("bill.csv"));
                zip.write(csvBytes);
                zip.closeEntry();
            }
            mockMvc.perform(multipart("/admin/ext/pay/reconcile/batches/upload")
                            .file(new MockMultipartFile("file", "bill.zip", "application/zip", zipOut.toByteArray()))
                            .header(ADMIN_TOKEN_HEADER, token)
                            .param("merchantId", String.valueOf(merchantId))
                            .param("billDate", billDate))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.data.sourceMode").value("MANUAL_UPLOAD"));
        }
    }

    private static void sendMockPaidNotify(
            MockMvc mockMvc,
            ObjectMapper mapper,
            MockPayChannelExecutor executor,
            String notifyToken,
            String mockSecret,
            String payOrderNo,
            BigDecimal amount
    ) throws Exception {
        String body = mapper.writeValueAsString(Map.of(
                "eventType", "PAYMENT",
                "payOrderNo", payOrderNo,
                "channelTradeNo", "MOCK_TX_" + payOrderNo,
                "amount", amount
        ));
        String ts = String.valueOf(Instant.now().getEpochSecond());
        String sig = executor.signMockNotify(mockSecret, ts, body);
        mockMvc.perform(post("/public/ext/pay/notify/mock/{token}", notifyToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .header("X-Mock-Pay-Timestamp", ts)
                        .header("X-Mock-Pay-Signature", sig)
                        .content(body))
                .andExpect(status().isOk());
    }

    private static ConfigurableApplicationContext startContext(String dbUrl) {
        return new SpringApplicationBuilder(SolidApplication.class)
                .run(
                        "--spring.profiles.active=test",
                        "--server.port=0",
                        "--spring.main.banner-mode=off",
                        "--spring.datasource.url=" + dbUrl,
                        "--spring.datasource.driver-class-name=org.h2.Driver",
                        "--spring.datasource.username=sa",
                        "--spring.datasource.password=",
                        "--spring.flyway.enabled=true",
                        "--ateng.solid.init.enabled=true",
                        "--ateng.solid.init.super-admin-password=Ateng@Test2026",
                        "--ateng.solid.auth.captcha-enabled=false",
                        "--ateng.boot.mybatis-plus.crypto.secret-key=0123456789abcdef0123456789abcdef",
                        "--ateng.solid.ext.pay.enabled=true"
                );
    }
}
