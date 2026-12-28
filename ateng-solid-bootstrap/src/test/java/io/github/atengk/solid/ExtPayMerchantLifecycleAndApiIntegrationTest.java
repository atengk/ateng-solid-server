package io.github.atengk.solid;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.github.atengk.boot.core.context.TenantContextHolder;
import io.github.atengk.boot.core.context.UserContextHolder;
import io.github.atengk.boot.flyway.spi.FlywayModuleRegistration;
import io.github.atengk.boot.mybatisplus.context.DataPermissionContextHolder;
import io.github.atengk.solid.common.spi.extension.SolidExtensionDescriptor;
import io.github.atengk.solid.common.spi.pay.PayChannelType;
import io.github.atengk.solid.common.spi.pay.PayGatewayService;
import io.github.atengk.solid.ext.pay.enums.ExtPayResultCode;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.slf4j.MDC;
import org.springframework.boot.builder.SpringApplicationBuilder;
import org.springframework.context.ConfigurableApplicationContext;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;

import java.security.KeyPair;
import java.security.KeyPairGenerator;
import java.util.Base64;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * {@code ext-pay} 统一商业支付中心关闭零装配、H2 MySQL/PostgreSQL 双库 Flyway {@code 250} 六表迁移、
 * {@code 65000 ~ 65011} 菜单权限种子与商户全生命周期 REST 集成测试。
 *
 * @author Ateng
 * @since 2026-12-17
 */
class ExtPayMerchantLifecycleAndApiIntegrationTest {

    private static final String ADMIN_TOKEN_HEADER = "satoken-admin";

    @AfterEach
    void clearContexts() {
        TenantContextHolder.clear();
        UserContextHolder.clear();
        DataPermissionContextHolder.clear();
        MDC.clear();
    }

    @Test
    @DisplayName("默认关闭态下零装配、零建表、零菜单种子且商户接口未挂载")
    void shouldStayAbsentWhenDisabled() throws Exception {
        String dbUrl = "jdbc:h2:mem:ext_pay_off_" + System.nanoTime()
                + ";MODE=MySQL;DATABASE_TO_LOWER=TRUE;DB_CLOSE_DELAY=-1";
        try (ConfigurableApplicationContext ctx = startContext(dbUrl, false)) {
            assertThat(ctx.getBeansOfType(SolidExtensionDescriptor.class).values())
                    .extracting(SolidExtensionDescriptor::getExtensionId)
                    .doesNotContain("pay");
            assertThat(ctx.getBeansOfType(FlywayModuleRegistration.class))
                    .doesNotContainKey("extPayFlywayRegistration");
            assertThat(ctx.containsBean("payMerchantController")).isFalse();
            assertThat(ctx.getBean(PayGatewayService.class).isAvailable()).isFalse();

            JdbcTemplate jdbc = ctx.getBean(JdbcTemplate.class);
            Integer tableCount = jdbc.queryForObject(
                    "SELECT COUNT(*) FROM INFORMATION_SCHEMA.TABLES WHERE LOWER(TABLE_NAME) IN "
                            + "('ext_pay_merchant','ext_pay_order','ext_pay_refund','ext_pay_notify_log',"
                            + "'ext_pay_reconcile_batch','ext_pay_reconcile_diff','flyway_schema_history_ext_pay')",
                    Integer.class
            );
            Integer menuCount = jdbc.queryForObject(
                    "SELECT COUNT(*) FROM sys_menu WHERE id BETWEEN 65000 AND 65011",
                    Integer.class
            );
            assertThat(tableCount).isZero();
            assertThat(menuCount).isZero();
        }
    }

    @ParameterizedTest(name = "enabled=true 双库模式：{0}")
    @ValueSource(strings = {"MySQL", "PostgreSQL"})
    @DisplayName("启用态下双库迁移建齐 6 表与 65000~65011 种子并完成商户加密托管 CRUD、校验拦截、轮换与有单禁删")
    void shouldMigrateAndRunMerchantLifecycleAcrossDualDialects(String mode) throws Exception {
        String dbUrl = "jdbc:h2:mem:ext_pay_" + mode + "_" + System.nanoTime()
                + ";MODE=" + mode + ";DATABASE_TO_LOWER=TRUE;DB_CLOSE_DELAY=-1";
        try (ConfigurableApplicationContext ctx = startContext(dbUrl, true)) {
            JdbcTemplate jdbc = ctx.getBean(JdbcTemplate.class);
            Integer tableCount = jdbc.queryForObject(
                    "SELECT COUNT(*) FROM INFORMATION_SCHEMA.TABLES WHERE LOWER(TABLE_NAME) IN "
                            + "('ext_pay_merchant','ext_pay_order','ext_pay_refund','ext_pay_notify_log',"
                            + "'ext_pay_reconcile_batch','ext_pay_reconcile_diff','flyway_schema_history_ext_pay')",
                    Integer.class
            );
            Integer menuCount = jdbc.queryForObject(
                    "SELECT COUNT(*) FROM sys_menu WHERE id BETWEEN 65000 AND 65011",
                    Integer.class
            );
            assertThat(tableCount).isEqualTo(7);
            assertThat(menuCount).isEqualTo(12);

            MockMvc mockMvc = Spec4TestFixtures.buildMockMvc(ctx);
            ObjectMapper mapper = ctx.getBean(ObjectMapper.class);
            String token = Spec4TestFixtures.loginAsSuperAdmin(mockMvc, mapper);

            // 1. 新增 MOCK 商户（携带无关 appPayAppId 应自动置空）并确认自动生成高熵密钥与 24 位令牌且不回传明文
            String createMockBody = mapper.writeValueAsString(Map.of(
                    "merchantName", "离线测试模拟商户",
                    "merchantCode", "mock-main",
                    "channelType", "MOCK",
                    "publicConfig", Map.of("appPayAppId", "wxIgnoredOnMock"),
                    "isDefault", true,
                    "enabled", true
            ));
            MvcResult mockRes = mockMvc.perform(post("/admin/ext/pay/merchants")
                            .header(ADMIN_TOKEN_HEADER, token)
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(createMockBody))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.code").value(200))
                    .andExpect(jsonPath("$.data.secretStatus.mockSecretConfigured").value(true))
                    .andReturn();
            JsonNode mockData = mapper.readTree(mockRes.getResponse().getContentAsString()).path("data");
            JsonNode mockAppPayNode = mockData.path("publicConfig").path("appPayAppId");
            assertThat(mockAppPayNode.isMissingNode() || mockAppPayNode.isNull()).isTrue();
            String mockId = mockData.path("id").asText();
            String firstNotifyUrl = mockData.path("notifyUrl").asText();
            assertThat(mockRes.getResponse().getContentAsString()).doesNotContain("mockSecret\":");

            // 2. 轮换回调防伪令牌应变更回调 URL
            MvcResult rotateRes = mockMvc.perform(post("/admin/ext/pay/merchants/{id}/rotate-notify-token", mockId)
                            .header(ADMIN_TOKEN_HEADER, token))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.code").value(200))
                    .andReturn();
            String secondNotifyUrl = mapper.readTree(rotateRes.getResponse().getContentAsString())
                    .path("data").path("notifyUrl").asText();
            assertThat(secondNotifyUrl).isNotEqualTo(firstNotifyUrl);

            // 3. 拦截微信 PKCS#1 私钥（126005）
            String pkcs1Body = mapper.writeValueAsString(Map.of(
                    "merchantName", "非法微信商户",
                    "merchantCode", "wx-bad",
                    "channelType", "WECHAT_PAY",
                    "publicConfig", Map.of(
                            "appId", "wx123",
                            "mchId", "1900001",
                            "merchantSerialNumber", "SN1",
                            "verifyMode", "AUTO_CERT"
                    ),
                    "secretConfig", Map.of(
                            "privateKeyPem", "-----BEGIN RSA PRIVATE KEY-----\nMIIB\n-----END RSA PRIVATE KEY-----",
                            "apiV3Key", "12345678901234567890123456789012"
                    )
            ));
            mockMvc.perform(post("/admin/ext/pay/merchants")
                            .header(ADMIN_TOKEN_HEADER, token)
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(pkcs1Body))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.code").value(ExtPayResultCode.PAY_CREDENTIAL_FORMAT_INVALID.getCode()));

            // 4. 新增合法微信公钥模式商户，再切换至自动证书模式留空编辑确认旧公钥清除
            KeyPairGenerator gen = KeyPairGenerator.getInstance("RSA");
            gen.initialize(2048);
            KeyPair kp = gen.generateKeyPair();
            String pkcs8 = "-----BEGIN PRIVATE KEY-----\n"
                    + Base64.getEncoder().encodeToString(kp.getPrivate().getEncoded())
                    + "\n-----END PRIVATE KEY-----";
            String pubPem = "-----BEGIN PUBLIC KEY-----\n"
                    + Base64.getEncoder().encodeToString(kp.getPublic().getEncoded())
                    + "\n-----END PUBLIC KEY-----";
            String wxBody = mapper.writeValueAsString(Map.of(
                    "merchantName", "微信直连测试",
                    "merchantCode", "wx-main",
                    "channelType", "WECHAT_PAY",
                    "isDefault", true,
                    "publicConfig", Map.of(
                            "appId", "wx123",
                            "appPayAppId", "wxAppPay001",
                            "mchId", "1900001",
                            "merchantSerialNumber", "SN1",
                            "verifyMode", "PUBLIC_KEY",
                            "wechatPayPublicKeyId", "PUB_ID_1"
                    ),
                    "secretConfig", Map.of(
                            "privateKeyPem", pkcs8,
                            "apiV3Key", "12345678901234567890123456789012",
                            "wechatPayPublicKey", pubPem
                    )
            ));
            MvcResult wxRes = mockMvc.perform(post("/admin/ext/pay/merchants")
                            .header(ADMIN_TOKEN_HEADER, token)
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(wxBody))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.code").value(200))
                    .andExpect(jsonPath("$.data.publicConfig.appPayAppId").value("wxAppPay001"))
                    .andExpect(jsonPath("$.data.secretStatus.wechatPayPublicKeyConfigured").value(true))
                    .andReturn();
            String wxId = mapper.readTree(wxRes.getResponse().getContentAsString()).path("data").path("id").asText();

            mockMvc.perform(get("/admin/ext/pay/merchants/{id}", wxId)
                            .header(ADMIN_TOKEN_HEADER, token))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.code").value(200))
                    .andExpect(jsonPath("$.data.publicConfig.appPayAppId").value("wxAppPay001"));

            PayGatewayService gatewayService = ctx.getBean(PayGatewayService.class);
            assertThat(gatewayService.listAvailableChannels(0L))
                    .containsExactly(PayChannelType.WECHAT_PAY, PayChannelType.MOCK);
            assertThat(gatewayService.listAvailableChannels(0L, "wx-main"))
                    .containsExactly(PayChannelType.WECHAT_PAY);

            String switchBody = mapper.writeValueAsString(Map.of(
                    "merchantName", "微信直连测试-自动证书",
                    "publicConfig", Map.of(
                            "appId", "wx123",
                            "appPayAppId", "wxAppPay002",
                            "mchId", "1900001",
                            "merchantSerialNumber", "SN1",
                            "verifyMode", "AUTO_CERT"
                    ),
                    "secretConfig", Map.of()
            ));
            mockMvc.perform(put("/admin/ext/pay/merchants/{id}", wxId)
                            .header(ADMIN_TOKEN_HEADER, token)
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(switchBody))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.code").value(200))
                    .andExpect(jsonPath("$.data.publicConfig.appPayAppId").value("wxAppPay002"))
                    .andExpect(jsonPath("$.data.secretStatus.privateKeyPemConfigured").value(true))
                    .andExpect(jsonPath("$.data.secretStatus.wechatPayPublicKeyConfigured").value(false));

            // 5. 插入模拟订单后删除商户必须被 126004 硬拦截；无流水微信商户可正常软删
            jdbc.update("INSERT INTO ext_pay_order "
                            + "(id, tenant_id, pay_order_no, merchant_id, merchant_code, channel_type, trade_scene, "
                            + "biz_type, biz_order_no, subject, total_amount, paid_amount, refunded_amount, currency, "
                            + "status, refund_status, notify_url, is_sandbox_test, expire_time, version, "
                            + "create_by, create_time, update_by, update_time, deleted) "
                            + "VALUES (990001, 0, 'PO_TEST_1', ?, 'mock-main', 'MOCK', 'NATIVE', 'SANDBOX_TEST', "
                            + "'BIZ_1', '测试', 1.00, 0.00, 0.00, 'CNY', 'WAITING', 'NONE', "
                            + "'http://localhost:28100/public/ext/pay/notify/mock/t', 1, CURRENT_TIMESTAMP, 0, "
                            + "'SYSTEM', CURRENT_TIMESTAMP, 'SYSTEM', CURRENT_TIMESTAMP, 0)",
                    Long.parseLong(mockId));
            mockMvc.perform(delete("/admin/ext/pay/merchants/{ids}", mockId)
                            .header(ADMIN_TOKEN_HEADER, token))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.code").value(ExtPayResultCode.PAY_MERCHANT_HAS_ORDERS.getCode()));

            mockMvc.perform(delete("/admin/ext/pay/merchants/{ids}", wxId)
                            .header(ADMIN_TOKEN_HEADER, token))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.code").value(200));

            mockMvc.perform(get("/admin/ext/pay/merchants/options")
                            .header(ADMIN_TOKEN_HEADER, token))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.data.length()").value(1));
        }
    }

    private static ConfigurableApplicationContext startContext(String dbUrl, boolean payEnabled) {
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
                        "--ateng.solid.ext.pay.enabled=" + payEnabled
                );
    }
}
