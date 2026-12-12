package io.github.atengk.solid;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.github.atengk.boot.core.context.TenantContextHolder;
import io.github.atengk.boot.core.context.UserContextHolder;
import io.github.atengk.boot.core.spi.TenantIgnoreTableProvider;
import io.github.atengk.boot.core.util.DigestUtil;
import io.github.atengk.boot.flyway.spi.FlywayModuleRegistration;
import io.github.atengk.boot.mybatisplus.context.DataPermissionContextHolder;
import io.github.atengk.boot.mybatisplus.handler.EncryptTypeHandler;
import io.github.atengk.boot.web.sign.signer.HmacSha256Signer;
import io.github.atengk.boot.web.sign.util.SignCanonicalUtil;
import io.github.atengk.solid.common.spi.extension.SolidExtensionDescriptor;
import io.github.atengk.solid.common.spi.open.OpenAppContextHolder;
import io.github.atengk.solid.ext.open.platform.entity.ExtOpenWebhook;
import io.github.atengk.solid.ext.open.platform.enums.OpenWebhookStatusEnum;
import io.github.atengk.solid.ext.open.platform.mapper.ExtOpenAppMapper;
import io.github.atengk.solid.ext.open.platform.mapper.ExtOpenWebhookMapper;
import io.github.atengk.solid.ext.open.platform.web.OpenPlatformAuthFilter;
import io.github.atengk.solid.system.mapper.SysRoleMapper;
import io.github.atengk.solid.system.mapper.SysRoleMenuMapper;
import io.github.atengk.solid.system.mapper.SysTenantMapper;
import io.github.atengk.solid.system.mapper.SysTenantPackageMapper;
import io.github.atengk.solid.system.mapper.SysTenantPackageMenuMapper;
import io.github.atengk.solid.system.mapper.SysUserMapper;
import io.github.atengk.solid.system.mapper.SysUserRoleMapper;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.slf4j.MDC;
import org.springframework.boot.builder.SpringApplicationBuilder;
import org.springframework.boot.test.autoconfigure.web.servlet.SpringBootMockMvcBuilderCustomizer;
import org.springframework.context.ConfigurableApplicationContext;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.setup.DefaultMockMvcBuilder;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.context.WebApplicationContext;

import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * 开放平台扩展（{@code ext-open-platform}）关闭零装配、H2 MySQL/PostgreSQL 双库独立 Flyway、
 * {@code StrictEncryptTypeHandler} 严格加密、管理台 CRUD 与双密钥轮换吊销、软删解绑 Webhook 及
 * {@code /open/v1/ping} 入站端到端链路单体集成测试。
 *
 * @author Ateng
 * @since 2026-12-12
 */
class ExtOpenPlatformLifecycleAndApiIntegrationTest {

    private static final String ADMIN_TOKEN_HEADER = "satoken-admin";
    private static final String TEST_CRYPTO_KEY = "ateng-solid-test-deterministic-key-32b";
    private static final HmacSha256Signer HMAC_SIGNER = new HmacSha256Signer();

    @AfterEach
    void clearContexts() {
        OpenAppContextHolder.clear();
        TenantContextHolder.clear();
        UserContextHolder.clear();
        DataPermissionContextHolder.clear();
        MDC.clear();
        EncryptTypeHandler.setGlobalSecretKey(TEST_CRYPTO_KEY);
    }

    @Test
    @DisplayName("默认关闭态（enabled=false）下零装配、零建表、零菜单种子且入站与后台端点未挂载")
    void shouldStayCompletelyAbsentWhenDisabled() throws Exception {
        String dbUrl = "jdbc:h2:mem:ext_open_platform_off_" + System.nanoTime()
                + ";MODE=MySQL;DATABASE_TO_LOWER=TRUE;DB_CLOSE_DELAY=-1";
        try (ConfigurableApplicationContext ctx = startContext(dbUrl, false, false)) {
            assertThat(ctx.getBeansOfType(SolidExtensionDescriptor.class).values())
                    .extracting(SolidExtensionDescriptor::getExtensionId)
                    .doesNotContain("open-platform");
            assertThat(ctx.getBeansOfType(FlywayModuleRegistration.class))
                    .doesNotContainKey("extOpenPlatformFlywayRegistration");
            assertThat(ctx.containsBean("openPlatformAuthFilterRegistration")).isFalse();

            JdbcTemplate jdbc = ctx.getBean(JdbcTemplate.class);
            Integer tableCount = jdbc.queryForObject(
                    "SELECT COUNT(*) FROM INFORMATION_SCHEMA.TABLES WHERE LOWER(TABLE_NAME) IN "
                            + "('ext_open_app', 'ext_open_webhook', 'ext_open_call_log', 'ext_open_webhook_log', "
                            + "'flyway_schema_history_ext_open_platform')",
                    Integer.class
            );
            Integer menuSeedCount = jdbc.queryForObject(
                    "SELECT COUNT(*) FROM sys_menu WHERE id BETWEEN 55000 AND 55007",
                    Integer.class
            );
            assertThat(tableCount).isZero();
            assertThat(menuSeedCount).isZero();

            MockMvc mockMvc = buildMockMvc(ctx);
            ObjectMapper mapper = ctx.getBean(ObjectMapper.class);
            String token = Spec4TestFixtures.loginAsSuperAdmin(mockMvc, mapper);
            mockMvc.perform(get("/admin/ext/open-platform/apps/page").header(ADMIN_TOKEN_HEADER, token))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.code").value(404));
            mockMvc.perform(get("/open/v1/ping"))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.code").value(401));
            mockMvc.perform(get("/open/v1/ping").header(ADMIN_TOKEN_HEADER, token))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.code").value(404));
        }
    }

    @ParameterizedTest(name = "enabled=true 双库模式：{0}")
    @ValueSource(strings = {"MySQL", "PostgreSQL"})
    @DisplayName("开启态完整执行双库迁移建表、严格加密、双密钥轮换吊销、入站验签限流与软删解绑")
    void shouldExecuteFullInboundPipelineAndAppManagementInDualDialects(String mode) throws Exception {
        String dbUrl = "jdbc:h2:mem:ext_open_platform_" + mode.toLowerCase() + "_" + System.nanoTime()
                + ";MODE=" + mode + ";DATABASE_TO_LOWER=TRUE;DB_CLOSE_DELAY=-1";
        try (ConfigurableApplicationContext ctx = startContext(dbUrl, true, true)) {
            assertThat(ctx.getBeansOfType(SolidExtensionDescriptor.class).values())
                    .anySatisfy(descriptor -> {
                        assertThat(descriptor.getExtensionId()).isEqualTo("open-platform");
                        assertThat(descriptor.exposeBeforeLogin()).isFalse();
                        assertThat(descriptor.isMonolithOnlyForFrontend()).isFalse();
                        assertThat(descriptor.isTenantPackageGated()).isTrue();
                    });
            assertThat(ctx.getBeansOfType(FlywayModuleRegistration.class))
                    .containsKey("extOpenPlatformFlywayRegistration");

            Set<String> ignoredTables = new HashSet<>();
            for (TenantIgnoreTableProvider provider : ctx.getBeansOfType(TenantIgnoreTableProvider.class).values()) {
                ignoredTables.addAll(provider.getIgnoreTables());
            }
            assertThat(ignoredTables)
                    .doesNotContain("ext_open_app", "ext_open_webhook", "ext_open_call_log", "ext_open_webhook_log");

            JdbcTemplate jdbc = ctx.getBean(JdbcTemplate.class);
            Integer tableCount = jdbc.queryForObject(
                    "SELECT COUNT(*) FROM INFORMATION_SCHEMA.TABLES WHERE LOWER(TABLE_NAME) IN "
                            + "('ext_open_app', 'ext_open_webhook', 'ext_open_call_log', 'ext_open_webhook_log', "
                            + "'flyway_schema_history_ext_open_platform')",
                    Integer.class
            );
            Integer menuCount = jdbc.queryForObject(
                    "SELECT COUNT(*) FROM sys_menu WHERE id BETWEEN 55000 AND 55007 AND platform_only = 0",
                    Integer.class
            );
            assertThat(tableCount).isEqualTo(5);
            assertThat(menuCount).isEqualTo(8);

            // 1. 种子一个业务租户（持有全部开放平台权限，验证非 0 租户锁死）
            Spec4TestFixtures.TenantMappers mappers = new Spec4TestFixtures.TenantMappers(
                    ctx.getBean(SysTenantPackageMapper.class),
                    ctx.getBean(SysTenantPackageMenuMapper.class),
                    ctx.getBean(SysTenantMapper.class),
                    ctx.getBean(SysRoleMapper.class),
                    ctx.getBean(SysRoleMenuMapper.class),
                    ctx.getBean(SysUserMapper.class),
                    ctx.getBean(SysUserRoleMapper.class)
            );
            Spec4TestFixtures.seedTenantWithUser(
                    mappers,
                    new Spec4TestFixtures.TenantSeed(
                            9801L, "开放平台租户套餐", 9810L, "T9810", "开放平台测试租户",
                            9820L, "开放平台管理员", "open_tenant_admin", 9830L,
                            "open_admin_user", "租户开放运维", "Ateng@9801",
                            List.of(1000L, 2000L, 55000L, 55001L, 55002L, 55003L, 55004L, 55005L, 55006L, 55007L)
                    )
            );

            MockMvc mockMvc = buildMockMvc(ctx);
            ObjectMapper mapper = ctx.getBean(ObjectMapper.class);
            String tenantToken = Spec4TestFixtures.loginAndGetToken(
                    mockMvc, mapper, "T9810", "open_admin_user", "Ateng@9801"
            );

            // 2. 查 Scope 目录
            mockMvc.perform(get("/admin/ext/open-platform/scopes").header(ADMIN_TOKEN_HEADER, tenantToken))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.code").value(200))
                    .andExpect(jsonPath("$.data[0].scope").value("open:ping:read"));

            // 3. 创建开放应用（一次返回 sk_ 明文，库中必须为 AES 密文）
            String createBody = mapper.writeValueAsString(Map.of(
                    "appName", "ERP 对接应用",
                    "scopes", List.of("open:ping:read"),
                    "rateLimitPerMinute", 4,
                    "remark", "集成测试"
            ));
            MvcResult createRes = mockMvc.perform(post("/admin/ext/open-platform/apps")
                            .header(ADMIN_TOKEN_HEADER, tenantToken)
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(createBody))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.code").value(200))
                    .andReturn();
            JsonNode createdData = mapper.readTree(
                    createRes.getResponse().getContentAsString(StandardCharsets.UTF_8)).path("data");
            long appId = Long.parseLong(createdData.path("id").asText());
            String appKey = createdData.path("appKey").asText();
            String firstSecret = createdData.path("appSecret").asText();
            assertThat(appKey).startsWith("ak_");
            assertThat(firstSecret).startsWith("sk_");

            String cipherInDb = jdbc.queryForObject(
                    "SELECT app_secret FROM ext_open_app WHERE id = ?", String.class, appId);
            assertThat(cipherInDb).isNotEqualTo(firstSecret).doesNotStartWith("sk_");

            // 列表与详情绝不回显明文密钥
            MvcResult detailRes = mockMvc.perform(get("/admin/ext/open-platform/apps/" + appId)
                            .header(ADMIN_TOKEN_HEADER, tenantToken))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.code").value(200))
                    .andExpect(jsonPath("$.data.secretMasked").isString())
                    .andReturn();
            assertThat(detailRes.getResponse().getContentAsString(StandardCharsets.UTF_8))
                    .doesNotContain(firstSecret);

            // 验证 StrictEncryptTypeHandler 密钥错配立即报错阻断
            ExtOpenAppMapper appMapper = ctx.getBean(ExtOpenAppMapper.class);
            EncryptTypeHandler.setGlobalSecretKey("wrong-secret-key-for-strict-check!!");
            try {
                assertThatThrownBy(() -> TenantContextHolder.runWithTenant(
                        9810L, () -> appMapper.selectById(appId)))
                        .isInstanceOf(Exception.class);
            } finally {
                EncryptTypeHandler.setGlobalSecretKey(TEST_CRYPTO_KEY);
            }

            // 4. 携管理员凭证与伪造 X-Tenant-Id 访问 /open/v1/ping，验证租户锁定为 9810 且上下文不泄漏
            MvcResult pingRes = performSignedPing(mockMvc, appKey, firstSecret, "n_ping_1", tenantToken, "0");
            pingRes.getResponse();
            assertThat(pingRes.getResponse().getStatus()).isEqualTo(200);
            JsonNode pingJson = mapper.readTree(pingRes.getResponse().getContentAsString(StandardCharsets.UTF_8));
            assertThat(pingJson.path("code").asInt()).isEqualTo(200);
            assertThat(pingJson.path("data").path("appKey").asText()).isEqualTo(appKey);
            assertThat(pingJson.path("data").path("tenantId").asText()).isEqualTo("9810");
            assertThat(OpenAppContextHolder.get()).isNull();

            // 5. 平滑轮换密钥（宽限期 24h）：新旧密钥双通，吊销副密钥后旧密钥即刻 401
            MvcResult rotateRes = mockMvc.perform(post("/admin/ext/open-platform/apps/" + appId + "/rotate-secret")
                            .header(ADMIN_TOKEN_HEADER, tenantToken)
                            .contentType(MediaType.APPLICATION_JSON)
                            .content("{\"gracePeriodHours\":24}"))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.code").value(200))
                    .andReturn();
            String secondSecret = mapper.readTree(
                    rotateRes.getResponse().getContentAsString(StandardCharsets.UTF_8))
                    .path("data").path("appSecret").asText();
            assertThat(secondSecret).startsWith("sk_").isNotEqualTo(firstSecret);

            // 旧密钥在宽限期内依然通过
            MvcResult gracePing = performSignedPing(mockMvc, appKey, firstSecret, "n_ping_2", null, null);
            assertThat(gracePing.getResponse().getStatus()).isEqualTo(200);

            // 立即吊销副密钥后，旧密钥即刻返回 401，新密钥仍通过
            mockMvc.perform(post("/admin/ext/open-platform/apps/" + appId + "/revoke-secondary-secret")
                            .header(ADMIN_TOKEN_HEADER, tenantToken))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.code").value(200));

            MvcResult revokedPing = performSignedPing(mockMvc, appKey, firstSecret, "n_ping_3", null, null);
            assertThat(revokedPing.getResponse().getStatus()).isEqualTo(401);

            MvcResult newKeyPing = performSignedPing(mockMvc, appKey, secondSecret, "n_ping_4", null, null);
            assertThat(newKeyPing.getResponse().getStatus()).isEqualTo(200);

            // 6. 验签失败（n_ping_3）不扣减配额，故 n_ping_5 为第 4 次有效调用（仍放行 200），第 5 次有效调用 n_ping_6 触发 429
            MvcResult fourthValidPing = performSignedPing(mockMvc, appKey, secondSecret, "n_ping_5", null, null);
            assertThat(fourthValidPing.getResponse().getStatus()).isEqualTo(200);

            MvcResult rateLimitedPing = performSignedPing(mockMvc, appKey, secondSecret, "n_ping_6", null, null);
            assertThat(rateLimitedPing.getResponse().getStatus()).isEqualTo(429);

            // 7. 异步调用审计日志落库可查
            waitForCallLogsAndAssert(mockMvc, mapper, tenantToken, appKey);

            // 8. 软删应用时同事务解绑弱关联 ext_open_webhook.app_id -> NULL（保留 Webhook 不级联删除）
            ExtOpenWebhookMapper webhookMapper = ctx.getBean(ExtOpenWebhookMapper.class);
            ExtOpenWebhook hook = new ExtOpenWebhook();
            hook.setTenantId(9810L);
            hook.setAppId(appId);
            hook.setWebhookName("弱关联订阅");
            hook.setTargetUrl("https://callback.example.com/hook");
            hook.setWebhookSecret("whsec_unit_test_secret_12345678");
            hook.setSubscribedEventsJson("[\"open.ping.test\"]");
            hook.setTimeoutMs(5000);
            hook.setMaxRetries(5);
            hook.setStatus(OpenWebhookStatusEnum.ACTIVE.getCode());
            hook.setConsecutiveFailures(0);
            hook.setSkippedCount(0L);
            TenantContextHolder.runWithTenant(9810L, () -> webhookMapper.insert(hook));

            mockMvc.perform(delete("/admin/ext/open-platform/apps/" + appId)
                            .header(ADMIN_TOKEN_HEADER, tenantToken))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.code").value(200));

            Long unboundAppId = jdbc.queryForObject(
                    "SELECT app_id FROM ext_open_webhook WHERE id = ?", Long.class, hook.getId());
            assertThat(unboundAppId).isNull();
        }
    }

    private static void waitForCallLogsAndAssert(
            MockMvc mockMvc,
            ObjectMapper mapper,
            String token,
            String appKey
    ) throws Exception {
        long deadline = System.currentTimeMillis() + 5000L;
        while (System.currentTimeMillis() < deadline) {
            MvcResult pageRes = mockMvc.perform(get("/admin/ext/open-platform/call-logs/page")
                            .header(ADMIN_TOKEN_HEADER, token)
                            .param("appKey", appKey))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.code").value(200))
                    .andReturn();
            JsonNode records = mapper.readTree(pageRes.getResponse().getContentAsString(StandardCharsets.UTF_8))
                    .path("data").path("records");
            if (records.isArray() && records.size() >= 3) {
                String logId = records.get(0).path("id").asText();
                MvcResult detailRes = mockMvc.perform(get("/admin/ext/open-platform/call-logs/" + logId)
                                .header(ADMIN_TOKEN_HEADER, token))
                        .andExpect(status().isOk())
                        .andExpect(jsonPath("$.code").value(200))
                        .andReturn();
                String body = detailRes.getResponse().getContentAsString(StandardCharsets.UTF_8);
                assertThat(body).doesNotContain("appSecret").doesNotContain("signature");
                return;
            }
            Thread.sleep(50L);
        }
        throw new AssertionError("等待开放平台入站调用审计日志异步落库超时");
    }

    private static MvcResult performSignedPing(
            MockMvc mockMvc,
            String appKey,
            String secret,
            String nonce,
            String extraAdminToken,
            String forgedTenantId
    ) throws Exception {
        String ts = String.valueOf(Instant.now().getEpochSecond());
        String canonical = SignCanonicalUtil.buildRequestCanonicalString(
                "GET", "/open/v1/ping", ts, nonce, Map.of(), DigestUtil.sha256Hex("")
        );
        String signature = HMAC_SIGNER.sign(canonical, secret);
        var builder = get("/open/v1/ping")
                .header(OpenPlatformAuthFilter.HEADER_APP_KEY, appKey)
                .header(OpenPlatformAuthFilter.HEADER_TIMESTAMP, ts)
                .header(OpenPlatformAuthFilter.HEADER_NONCE, nonce)
                .header(OpenPlatformAuthFilter.HEADER_SIGNATURE, signature);
        if (extraAdminToken != null) {
            builder.header(ADMIN_TOKEN_HEADER, extraAdminToken);
        }
        if (forgedTenantId != null) {
            builder.header("X-Tenant-Id", forgedTenantId);
        }
        return mockMvc.perform(builder).andReturn();
    }

    private static ConfigurableApplicationContext startContext(String dbUrl, boolean enabled, boolean multiTenant) {
        return new SpringApplicationBuilder(SolidApplication.class)
                .run(
                        "--spring.profiles.active=test",
                        "--server.port=0",
                        "--spring.main.banner-mode=off",
                        "--spring.flyway.enabled=true",
                        "--spring.datasource.url=" + dbUrl,
                        "--ateng.solid.init.enabled=true",
                        "--ateng.solid.init.super-admin-password=Ateng@Test2026",
                        "--ateng.solid.auth.captcha-enabled=false",
                        "--ateng.solid.tenant.enabled=" + multiTenant,
                        "--ateng.boot.mybatis-plus.tenant.enabled=" + multiTenant,
                        "--ateng.solid.ext.open-platform.enabled=" + enabled,
                        "--ateng.boot.webhook.enabled=" + enabled
                );
    }

    private static MockMvc buildMockMvc(ConfigurableApplicationContext ctx) {
        WebApplicationContext wac = (WebApplicationContext) ctx;
        DefaultMockMvcBuilder builder = MockMvcBuilders.webAppContextSetup(wac);
        new SpringBootMockMvcBuilderCustomizer(wac).customize(builder);
        return builder.build();
    }
}
