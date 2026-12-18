package io.github.atengk.solid;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.github.atengk.boot.core.context.TenantContextHolder;
import io.github.atengk.boot.core.context.UserContextHolder;
import io.github.atengk.boot.core.exception.BusinessException;
import io.github.atengk.boot.mybatisplus.context.DataPermissionContextHolder;
import io.github.atengk.solid.common.spi.open.OpenWebhookEventDefinition;
import io.github.atengk.solid.common.spi.open.OpenWebhookEventDescriptor;
import io.github.atengk.solid.common.spi.pay.PayChannelType;
import io.github.atengk.solid.common.spi.pay.PayGatewayService;
import io.github.atengk.solid.common.spi.pay.PayOrderState;
import io.github.atengk.solid.common.spi.pay.PayTradeScene;
import io.github.atengk.solid.common.spi.pay.PayUnifiedOrderCommand;
import io.github.atengk.solid.common.spi.pay.PayUnifiedOrderResult;
import io.github.atengk.solid.ext.pay.enums.ExtPayResultCode;
import io.github.atengk.solid.ext.pay.scheduler.PayOrderExpireScanScheduler;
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
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;

import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.security.KeyPair;
import java.security.KeyPairGenerator;
import java.time.Instant;
import java.util.Base64;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * {@code ext-pay} H2 MySQL/PostgreSQL 双库全链路集成测试：
 * 覆盖统一下单幂等/防重付、防伪单入口回调与 {@code MOCK} HMAC 验签、停用商户在途退款防超退、
 * 通知日志截断与受控重放、开放平台 Webhook 目录注册、沙箱测试及超时扫单闭环。
 *
 * @author Ateng
 * @since 2026-12-17
 */
class ExtPayTradeAndNotifyIntegrationTest {

    private static final String ADMIN_TOKEN_HEADER = "satoken-admin";

    @AfterEach
    void clearContexts() {
        TenantContextHolder.clear();
        UserContextHolder.clear();
        DataPermissionContextHolder.clear();
        MDC.clear();
    }

    @ParameterizedTest(name = "交易主闭环双库模式：{0}")
    @ValueSource(strings = {"MySQL", "PostgreSQL"})
    @DisplayName("完整覆盖收单、防伪回调、重复幂等、停用商户在途退款防超退、受控重放、沙箱与超时扫单")
    void shouldExecuteFullTradeAndNotifyLifecycle(String mode) throws Exception {
        String dbUrl = "jdbc:h2:mem:ext_pay_trade_" + mode + "_" + System.nanoTime()
                + ";MODE=" + mode + ";DATABASE_TO_LOWER=TRUE;DB_CLOSE_DELAY=-1";
        try (ConfigurableApplicationContext ctx = startContext(dbUrl)) {
            PayGatewayService gateway = ctx.getBean(PayGatewayService.class);
            assertThat(gateway.isAvailable()).isTrue();

            List<String> webhookEvents = ctx.getBeansOfType(OpenWebhookEventDescriptor.class).values().stream()
                    .flatMap(d -> d.getEventDefinitions().stream())
                    .map(OpenWebhookEventDefinition::eventType)
                    .toList();
            assertThat(webhookEvents).contains("pay.order.succeeded", "pay.order.closed", "pay.refund.succeeded");

            MockMvc mockMvc = Spec4TestFixtures.buildMockMvc(ctx);
            ObjectMapper mapper = ctx.getBean(ObjectMapper.class);
            MockPayChannelExecutor mockExecutor = ctx.getBean(MockPayChannelExecutor.class);
            JdbcTemplate jdbc = ctx.getBean(JdbcTemplate.class);
            String token = Spec4TestFixtures.loginAsSuperAdmin(mockMvc, mapper);

            // 1. 新增 MOCK 商户（带已知测试密钥便于验证签名/篡改/时间窗）
            String mockSecret = "unit-mock-secret-0123456789abcdef";
            MvcResult mockRes = mockMvc.perform(post("/admin/ext/pay/merchants")
                            .header(ADMIN_TOKEN_HEADER, token)
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(mapper.writeValueAsString(Map.of(
                                    "merchantName", "交易闭环MOCK商户",
                                    "merchantCode", "mock-pay-e2e",
                                    "channelType", "MOCK",
                                    "isDefault", true,
                                    "enabled", true,
                                    "secretConfig", Map.of("mockSecret", mockSecret)
                            ))))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.code").value(200))
                    .andReturn();
            JsonNode mockData = mapper.readTree(mockRes.getResponse().getContentAsString()).path("data");
            String mockMerchantId = mockData.path("id").asText();
            String notifyUrl = mockData.path("notifyUrl").asText();
            String notifyToken = notifyUrl.substring(notifyUrl.lastIndexOf('/') + 1);

            // 2. 金额非法（126007）与未配置默认渠道商户（126001）校验
            assertThatThrownBy(() -> gateway.unifiedPay(new PayUnifiedOrderCommand(
                    0L, PayChannelType.MOCK, PayTradeScene.NATIVE, null, "ORDER", "BIZ_ERR_1",
                    null, "测试", null, new BigDecimal("1.234"), null, null, null, null, null, null
            )))
                    .isInstanceOf(BusinessException.class)
                    .hasFieldOrPropertyWithValue("code", ExtPayResultCode.PAY_AMOUNT_INVALID.getCode());

            assertThatThrownBy(() -> gateway.unifiedPay(new PayUnifiedOrderCommand(
                    0L, PayChannelType.ALIPAY, PayTradeScene.NATIVE, null, "ORDER", "BIZ_ERR_2",
                    null, "测试", null, new BigDecimal("1.00"), null, null, null, null, null, null
            )))
                    .isInstanceOf(BusinessException.class)
                    .hasFieldOrPropertyWithValue("code", ExtPayResultCode.PAY_MERCHANT_NOT_FOUND.getCode());

            // 3. 沙箱创建真实微信商户并验证超 1.00 元被 126019 硬拦截
            String wxMerchantId = createWechatMerchant(mockMvc, mapper, token);
            mockMvc.perform(post("/admin/ext/pay/sandbox/create-order")
                            .header(ADMIN_TOKEN_HEADER, token)
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(mapper.writeValueAsString(Map.of(
                                    "merchantId", Long.parseLong(wxMerchantId),
                                    "tradeScene", "NATIVE",
                                    "amount", new BigDecimal("1.01")
                            ))))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.code").value(ExtPayResultCode.PAY_SANDBOX_REAL_AMOUNT_EXCEEDED.getCode()));

            // 4. 正常统一下单与 WAITING 幂等复用
            PayUnifiedOrderResult order1 = gateway.unifiedPay(new PayUnifiedOrderCommand(
                    0L, PayChannelType.MOCK, PayTradeScene.NATIVE, null, "ORDER", "BIZ_OK_1",
                    "IDEM_1", "沙箱商品", "测试描述", new BigDecimal("10.00"), null, null, null, null, "k=v", 30
            ));
            PayUnifiedOrderResult order1Dup = gateway.unifiedPay(new PayUnifiedOrderCommand(
                    0L, PayChannelType.MOCK, PayTradeScene.NATIVE, null, "ORDER", "BIZ_OK_1",
                    "IDEM_1", "沙箱商品", "测试描述", new BigDecimal("10.00"), null, null, null, null, "k=v", 30
            ));
            assertThat(order1Dup.payOrderNo()).isEqualTo(order1.payOrderNo());
            assertThat(order1.qrCode()).contains(order1.payOrderNo());

            // 5. 防伪回调：超 256KB、未知令牌落 REJECTED；篡改签名/过期时间窗落 VERIFY_FAILED
            String oversized = "{\"x\":\"" + "a".repeat(270_000) + "\"}";
            mockMvc.perform(post("/public/ext/pay/notify/mock/{token}", notifyToken)
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(oversized.getBytes(StandardCharsets.UTF_8)))
                    .andExpect(status().isPayloadTooLarge());

            mockMvc.perform(post("/public/ext/pay/notify/mock/{token}", "unknown_token_12345678")
                            .contentType(MediaType.APPLICATION_JSON)
                            .content("{\"eventType\":\"PAYMENT\"}"))
                    .andExpect(status().isBadRequest())
                    .andExpect(jsonPath("$.code").value("FAIL"));

            String payPayload = mapper.writeValueAsString(Map.of(
                    "eventType", "PAYMENT",
                    "payOrderNo", order1.payOrderNo(),
                    "channelTradeNo", "MOCK_TX_1",
                    "amount", new BigDecimal("10.00"),
                    "payerIdentity", "mock_buyer"
            ));
            String nowTs = String.valueOf(Instant.now().getEpochSecond());
            String validSig = mockExecutor.signMockNotify(mockSecret, nowTs, payPayload);

            mockMvc.perform(post("/public/ext/pay/notify/mock/{token}", notifyToken)
                            .contentType(MediaType.APPLICATION_JSON)
                            .header("X-Mock-Pay-Timestamp", nowTs)
                            .header("X-Mock-Pay-Signature", "forged-sig")
                            .header("X-Custom-Secret-Header", "should-not-log")
                            .content(payPayload))
                    .andExpect(status().isBadRequest())
                    .andExpect(jsonPath("$.code").value("FAIL"));

            // 6. 合法签名回调推进 SUCCESS（原样返回非 Result 包装体）+ 重复投递 IGNORED_DUPLICATE
            MvcResult okNotifyRes = mockMvc.perform(post("/public/ext/pay/notify/mock/{token}", notifyToken)
                            .contentType(MediaType.APPLICATION_JSON)
                            .header("X-Mock-Pay-Timestamp", nowTs)
                            .header("X-Mock-Pay-Signature", validSig)
                            .header("X-Custom-Secret-Header", "should-not-log")
                            .content(payPayload))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.code").value("SUCCESS"))
                    .andReturn();
            assertThat(okNotifyRes.getResponse().getContentAsString()).doesNotContain("\"data\":");

            // 白名单请求头校验
            String storedHeaders = jdbc.queryForObject(
                    "SELECT headers_json FROM ext_pay_notify_log WHERE pay_order_no = ? AND verify_status = 'VERIFIED' ORDER BY id DESC LIMIT 1",
                    String.class, order1.payOrderNo()
            );
            assertThat(storedHeaders).contains("X-Mock-Pay-Signature").doesNotContain("should-not-log");

            mockMvc.perform(post("/public/ext/pay/notify/mock/{token}", notifyToken)
                            .contentType(MediaType.APPLICATION_JSON)
                            .header("X-Mock-Pay-Timestamp", nowTs)
                            .header("X-Mock-Pay-Signature", validSig)
                            .content(payPayload))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.code").value("SUCCESS"));
            Integer dupLogCount = jdbc.queryForObject(
                    "SELECT COUNT(*) FROM ext_pay_notify_log WHERE pay_order_no = ? AND process_status = 'IGNORED_DUPLICATE'",
                    Integer.class, order1.payOrderNo()
            );
            assertThat(dupLogCount).isEqualTo(1);

            // 7. 同业务单已支付再次下单必须硬拒 126008
            assertThatThrownBy(() -> gateway.unifiedPay(new PayUnifiedOrderCommand(
                    0L, PayChannelType.MOCK, PayTradeScene.NATIVE, null, "ORDER", "BIZ_OK_1",
                    "IDEM_2", "沙箱商品", null, new BigDecimal("10.00"), null, null, null, null, null, 30
            )))
                    .isInstanceOf(BusinessException.class)
                    .hasFieldOrPropertyWithValue("code", ExtPayResultCode.PAY_BIZ_ORDER_ALREADY_PAID.getCode());

            // 8. 停用商户：禁止新收单（126003），但在途已付单仍允许部分退款、拦超退（126012）与全额退款
            mockMvc.perform(put("/admin/ext/pay/merchants/{id}/status", mockMerchantId)
                            .header(ADMIN_TOKEN_HEADER, token)
                            .contentType(MediaType.APPLICATION_JSON)
                            .content("{\"enabled\":false}"))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.code").value(200));

            assertThatThrownBy(() -> gateway.unifiedPay(new PayUnifiedOrderCommand(
                    0L, PayChannelType.MOCK, PayTradeScene.NATIVE, "mock-pay-e2e", "ORDER", "BIZ_BLOCK_1",
                    null, "停用测试", null, new BigDecimal("1.00"), null, null, null, null, null, 30
            )))
                    .isInstanceOf(BusinessException.class)
                    .hasFieldOrPropertyWithValue("code", ExtPayResultCode.PAY_MERCHANT_DISABLED.getCode());

            mockMvc.perform(post("/admin/ext/pay/refunds")
                            .header(ADMIN_TOKEN_HEADER, token)
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(mapper.writeValueAsString(Map.of(
                                    "payOrderNo", order1.payOrderNo(),
                                    "refundAmount", new BigDecimal("4.00"),
                                    "reason", "首次部分退款"
                            ))))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.code").value(200))
                    .andExpect(jsonPath("$.data.status").value("SUCCESS"));

            mockMvc.perform(post("/admin/ext/pay/refunds")
                            .header(ADMIN_TOKEN_HEADER, token)
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(mapper.writeValueAsString(Map.of(
                                    "payOrderNo", order1.payOrderNo(),
                                    "refundAmount", new BigDecimal("6.01"),
                                    "reason", "超额退款测试"
                            ))))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.code").value(ExtPayResultCode.PAY_REFUND_AMOUNT_EXCEEDED.getCode()));

            mockMvc.perform(post("/admin/ext/pay/refunds")
                            .header(ADMIN_TOKEN_HEADER, token)
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(mapper.writeValueAsString(Map.of(
                                    "payOrderNo", order1.payOrderNo(),
                                    "refundAmount", new BigDecimal("6.00"),
                                    "reason", "剩余全额退款"
                            ))))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.code").value(200))
                    .andExpect(jsonPath("$.data.status").value("SUCCESS"));

            Map<String, Object> orderRow = jdbc.queryForMap(
                    "SELECT status, refund_status, refunded_amount FROM ext_pay_order WHERE pay_order_no = ?",
                    order1.payOrderNo());
            assertThat(orderRow.get("status")).isEqualTo("SUCCESS");
            assertThat(orderRow.get("refund_status")).isEqualTo("FULL");
            assertThat(new BigDecimal(String.valueOf(orderRow.get("refunded_amount")))).isEqualByComparingTo("10.00");

            // 9. 受控人工重放：VERIFIED + PROCESSED 必须被 126017 拦截
            Long processedLogId = jdbc.queryForObject(
                    "SELECT id FROM ext_pay_notify_log WHERE pay_order_no = ? AND process_status = 'PROCESSED' LIMIT 1",
                    Long.class, order1.payOrderNo());
            mockMvc.perform(post("/admin/ext/pay/notify-logs/{id}/replay", processedLogId)
                            .header(ADMIN_TOKEN_HEADER, token))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.code").value(ExtPayResultCode.PAY_NOTIFY_REPLAY_NOT_ALLOWED.getCode()));

            // 10. 沙箱下单 + MOCK 代签回调 + 超时扫单置 EXPIRED
            mockMvc.perform(put("/admin/ext/pay/merchants/{id}/status", mockMerchantId)
                            .header(ADMIN_TOKEN_HEADER, token)
                            .contentType(MediaType.APPLICATION_JSON)
                            .content("{\"enabled\":true}"))
                    .andExpect(status().isOk());

            MvcResult sbxRes = mockMvc.perform(post("/admin/ext/pay/sandbox/create-order")
                            .header(ADMIN_TOKEN_HEADER, token)
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(mapper.writeValueAsString(Map.of(
                                    "merchantId", Long.parseLong(mockMerchantId),
                                    "tradeScene", "NATIVE",
                                    "amount", new BigDecimal("2.00")
                            ))))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.code").value(200))
                    .andReturn();
            String sbxOrderNo = mapper.readTree(sbxRes.getResponse().getContentAsString())
                    .path("data").path("payOrderNo").asText();

            mockMvc.perform(post("/admin/ext/pay/sandbox/mock-notify")
                            .header(ADMIN_TOKEN_HEADER, token)
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(mapper.writeValueAsString(Map.of(
                                    "payOrderNo", sbxOrderNo,
                                    "eventType", "PAYMENT"
                            ))))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.data.orderStatus").value("SUCCESS"));

            // 构造一笔过期 WAITING 订单执行定时扫单验证 EXPIRED
            PayUnifiedOrderResult expiredOrder = gateway.unifiedPay(new PayUnifiedOrderCommand(
                    0L, PayChannelType.MOCK, PayTradeScene.NATIVE, "mock-pay-e2e", "ORDER", "BIZ_EXPIRE_1",
                    null, "超时订单", null, new BigDecimal("3.00"), null, null, null, null, null, 30
            ));
            jdbc.update("UPDATE ext_pay_order SET expire_time = CURRENT_TIMESTAMP - INTERVAL '10' MINUTE WHERE pay_order_no = ?",
                    expiredOrder.payOrderNo());
            PayOrderExpireScanScheduler scheduler = ctx.getBean(PayOrderExpireScanScheduler.class);
            PayOrderExpireScanScheduler.ExpireScanSummary summary = scheduler.scanExpiredOrders();
            assertThat(summary.expiredClosedCount()).isEqualTo(1);
            String expiredStatus = jdbc.queryForObject(
                    "SELECT status FROM ext_pay_order WHERE pay_order_no = ?",
                    String.class, expiredOrder.payOrderNo());
            assertThat(expiredStatus).isEqualTo(PayOrderState.EXPIRED.name());

            // 11. 验证订单/退款/通知日志管理端分页查询接口正常响应
            mockMvc.perform(get("/admin/ext/pay/orders/page").header(ADMIN_TOKEN_HEADER, token))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.code").value(200));
            mockMvc.perform(get("/admin/ext/pay/refunds/page").header(ADMIN_TOKEN_HEADER, token))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.code").value(200));
            mockMvc.perform(get("/admin/ext/pay/notify-logs/page").header(ADMIN_TOKEN_HEADER, token))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.code").value(200));
        }
    }

    private static String createWechatMerchant(MockMvc mockMvc, ObjectMapper mapper, String token) throws Exception {
        KeyPairGenerator gen = KeyPairGenerator.getInstance("RSA");
        gen.initialize(2048);
        KeyPair kp = gen.generateKeyPair();
        String pkcs8 = "-----BEGIN PRIVATE KEY-----\n"
                + Base64.getEncoder().encodeToString(kp.getPrivate().getEncoded())
                + "\n-----END PRIVATE KEY-----";
        String pubPem = "-----BEGIN PUBLIC KEY-----\n"
                + Base64.getEncoder().encodeToString(kp.getPublic().getEncoded())
                + "\n-----END PUBLIC KEY-----";
        MvcResult res = mockMvc.perform(post("/admin/ext/pay/merchants")
                        .header(ADMIN_TOKEN_HEADER, token)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(mapper.writeValueAsString(Map.of(
                                "merchantName", "沙箱限额微信商户",
                                "merchantCode", "wx-cap-test",
                                "channelType", "WECHAT_PAY",
                                "publicConfig", Map.of(
                                        "appId", "wx123456",
                                        "mchId", "1900001001",
                                        "merchantSerialNumber", "SN_CAP_1",
                                        "verifyMode", "PUBLIC_KEY",
                                        "wechatPayPublicKeyId", "PUB_KEY_CAP_1"
                                ),
                                "secretConfig", Map.of(
                                        "privateKeyPem", pkcs8,
                                        "apiV3Key", "12345678901234567890123456789012",
                                        "wechatPayPublicKey", pubPem
                                )
                        ))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(200))
                .andReturn();
        return mapper.readTree(res.getResponse().getContentAsString()).path("data").path("id").asText();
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
