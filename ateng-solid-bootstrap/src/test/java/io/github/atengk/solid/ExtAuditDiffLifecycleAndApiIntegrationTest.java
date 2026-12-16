package io.github.atengk.solid;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.github.atengk.boot.core.audit.OperateTypeEnum;
import io.github.atengk.boot.core.context.MessageContextPropagator;
import io.github.atengk.boot.core.context.TenantContextHolder;
import io.github.atengk.boot.core.context.UserContextHolder;
import io.github.atengk.boot.core.enums.IBaseEnum;
import io.github.atengk.boot.core.enums.SensitiveType;
import io.github.atengk.boot.core.spi.TenantIgnoreTableProvider;
import io.github.atengk.boot.flyway.spi.FlywayModuleRegistration;
import io.github.atengk.boot.mybatisplus.handler.EncryptTypeHandler;
import io.github.atengk.solid.common.constant.SolidConstants;
import io.github.atengk.solid.common.spi.audit.AuditDiffBizTypeProvider;
import io.github.atengk.solid.common.spi.audit.AuditDiffBizTypes;
import io.github.atengk.solid.common.spi.audit.AuditDiffCollectionSpec;
import io.github.atengk.solid.common.spi.audit.AuditDiffCommand;
import io.github.atengk.solid.common.spi.audit.AuditDiffFieldSpec;
import io.github.atengk.solid.common.spi.audit.AuditDiffLabeledValue;
import io.github.atengk.solid.common.spi.audit.AuditDiffService;
import io.github.atengk.solid.common.spi.audit.NoopAuditDiffService;
import io.github.atengk.solid.common.spi.extension.SolidExtensionDescriptor;
import io.github.atengk.solid.ext.auditdiff.autoconfigure.ExtAuditDiffAutoConfiguration;
import io.github.atengk.solid.ext.auditdiff.enums.ExtAuditDiffResultCode;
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
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.ConfigurableApplicationContext;
import org.springframework.context.annotation.Bean;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.setup.DefaultMockMvcBuilder;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.context.WebApplicationContext;

import java.nio.charset.StandardCharsets;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.BooleanSupplier;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * 字段级数据变更 Diff 审计扩展（{@code ext-audit-diff}）默认关闭联动零装配、H2 MySQL/PostgreSQL 双库独立 Flyway 迁移、
 * 三道永久不可逆防线（PII 掩码、密码熔断与 {@code SysConfigDiffFieldRedactor} 动态遮蔽/非敏豁免）、服务端集合芯片归并、
 * {@code tenantIdOverride} 隔离、防 IDOR 与 {@code by-trace} 只读四端点集成测试。
 *
 * @author Ateng
 * @since 2026-12-15
 */
class ExtAuditDiffLifecycleAndApiIntegrationTest {

    private static final String ADMIN_TOKEN_HEADER = "satoken-admin";
    private static final String TEST_CRYPTO_KEY = "ateng-solid-test-deterministic-key-32b";

    @AfterEach
    void clearContexts() {
        TenantContextHolder.clear();
        UserContextHolder.clear();
        MDC.clear();
        EncryptTypeHandler.setGlobalSecretKey(TEST_CRYPTO_KEY);
    }

    @Test
    @DisplayName("默认关闭态下自动关闭底座引擎、零建表、零菜单种子、SPI 维持 Noop 且全部端点返回 404")
    void shouldStayCompletelyAbsentWhenDisabled() throws Exception {
        String dbUrl = "jdbc:h2:mem:ext_audit_diff_off_" + System.nanoTime()
                + ";MODE=MySQL;DATABASE_TO_LOWER=TRUE;DB_CLOSE_DELAY=-1";
        try (ConfigurableApplicationContext ctx = startContext(dbUrl, false, false)) {
            assertThat(ctx.getEnvironment().getProperty("ateng.boot.audit-diff.enabled", Boolean.class)).isFalse();
            assertThat(ctx.containsBean("auditDiffTemplate")).isFalse();
            assertThat(ctx.containsBean("auditDiffQueryController")).isFalse();
            assertThat(ctx.containsBean("auditDiffCleanupScheduler")).isFalse();
            assertThat(ctx.getBeansOfType(SolidExtensionDescriptor.class).values())
                    .extracting(SolidExtensionDescriptor::getExtensionId)
                    .doesNotContain("audit-diff");
            assertThat(ctx.getBeansOfType(FlywayModuleRegistration.class))
                    .doesNotContainKey("extAuditDiffFlywayRegistration");

            AuditDiffService spi = ctx.getBean(AuditDiffService.class);
            assertThat(spi).isInstanceOf(NoopAuditDiffService.class);
            assertThat(spi.isEnabled()).isFalse();

            JdbcTemplate jdbc = ctx.getBean(JdbcTemplate.class);
            Integer tableCount = jdbc.queryForObject(
                    "SELECT COUNT(*) FROM INFORMATION_SCHEMA.TABLES WHERE LOWER(TABLE_NAME) IN "
                            + "('ext_audit_diff', 'flyway_schema_history_ext_audit_diff')",
                    Integer.class
            );
            Integer menuCount = jdbc.queryForObject(
                    "SELECT COUNT(*) FROM sys_menu WHERE id BETWEEN 60000 AND 60001",
                    Integer.class
            );
            assertThat(tableCount).isZero();
            assertThat(menuCount).isZero();

            MockMvc mockMvc = buildMockMvc(ctx);
            ObjectMapper mapper = ctx.getBean(ObjectMapper.class);
            String token = Spec4TestFixtures.loginAsSuperAdmin(mockMvc, mapper);
            mockMvc.perform(get("/admin/ext/audit-diff/page").header(ADMIN_TOKEN_HEADER, token))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.code").value(404));
            mockMvc.perform(get("/admin/ext/audit-diff/biz-types").header(ADMIN_TOKEN_HEADER, token))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.code").value(404));
        }
    }

    @ParameterizedTest(name = "enabled=true 双库模式：{0}")
    @ValueSource(strings = {"MySQL", "PostgreSQL"})
    @DisplayName("开启态完整执行双库迁移、三道防线、集合芯片归并、租户防越权与只读四端点契约")
    void shouldExecuteFullAuditDiffLifecycleAndReadonlyApiInDualDialects(String mode) throws Exception {
        String dbUrl = "jdbc:h2:mem:ext_audit_diff_" + mode.toLowerCase() + "_" + System.nanoTime()
                + ";MODE=" + mode + ";DATABASE_TO_LOWER=TRUE;DB_CLOSE_DELAY=-1";
        try (ConfigurableApplicationContext ctx = startContext(dbUrl, true, true)) {
            assertThat(ctx.getEnvironment().getProperty("ateng.boot.audit-diff.enabled", Boolean.class)).isTrue();
            assertThat(ctx.getBeansOfType(SolidExtensionDescriptor.class).values())
                    .anySatisfy(descriptor -> {
                        assertThat(descriptor.getExtensionId()).isEqualTo("audit-diff");
                        assertThat(descriptor.exposeBeforeLogin()).isFalse();
                        assertThat(descriptor.isMonolithOnlyForFrontend()).isFalse();
                        assertThat(descriptor.isTenantPackageGated()).isTrue();
                    });

            FlywayModuleRegistration registration = ctx.getBeansOfType(FlywayModuleRegistration.class)
                    .get("extAuditDiffFlywayRegistration");
            assertThat(registration).isNotNull();
            assertThat(registration.getOrder()).isEqualTo(ExtAuditDiffAutoConfiguration.AUDIT_DIFF_FLYWAY_ORDER);
            assertThat(registration.getOrder()).isEqualTo(200);

            AuditDiffService auditDiffService = ctx.getBean(AuditDiffService.class);
            assertThat(auditDiffService.isEnabled()).isTrue();

            Set<String> ignoredTables = new HashSet<>();
            for (TenantIgnoreTableProvider provider : ctx.getBeansOfType(TenantIgnoreTableProvider.class).values()) {
                ignoredTables.addAll(provider.getIgnoreTables());
            }
            assertThat(ignoredTables).doesNotContain("ext_audit_diff");

            for (ExtAuditDiffResultCode resultCode : ExtAuditDiffResultCode.values()) {
                assertThat(resultCode.getCode()).isBetween(121001, 121999);
            }
            assertThat(IBaseEnum.class.isAssignableFrom(ExtAuditDiffResultCode.class)).isFalse();

            JdbcTemplate jdbc = ctx.getBean(JdbcTemplate.class);
            Integer tableCount = jdbc.queryForObject(
                    "SELECT COUNT(*) FROM INFORMATION_SCHEMA.TABLES WHERE LOWER(TABLE_NAME) IN "
                            + "('ext_audit_diff', 'flyway_schema_history_ext_audit_diff')",
                    Integer.class
            );
            Integer menuCount = jdbc.queryForObject(
                    "SELECT COUNT(*) FROM sys_menu WHERE id BETWEEN 60000 AND 60001 AND platform_only = 0",
                    Integer.class
            );
            assertThat(tableCount).isEqualTo(2);
            assertThat(menuCount).isEqualTo(2);

            // 1. 初始化两个独立租户及授权了 60000~60001 菜单权限的运维账号
            Spec4TestFixtures.TenantMappers mappers = new Spec4TestFixtures.TenantMappers(
                    ctx.getBean(SysTenantPackageMapper.class),
                    ctx.getBean(SysTenantPackageMenuMapper.class),
                    ctx.getBean(SysTenantMapper.class),
                    ctx.getBean(SysRoleMapper.class),
                    ctx.getBean(SysRoleMenuMapper.class),
                    ctx.getBean(SysUserMapper.class),
                    ctx.getBean(SysUserRoleMapper.class)
            );
            Spec4TestFixtures.seedTenantWithUser(mappers, new Spec4TestFixtures.TenantSeed(
                    70101L, "审计套餐A", 71101L, "711010", "租户A",
                    72101L, "审计员A", "auditor_a", 73101L, "auditora", "审计员甲",
                    "Ateng@Test2026", List.of(4000L, 60000L, 60001L)
            ));
            Spec4TestFixtures.seedTenantWithUser(mappers, new Spec4TestFixtures.TenantSeed(
                    70102L, "审计套餐B", 71102L, "711020", "租户B",
                    72102L, "审计员B", "auditor_b", 73102L, "auditorb", "审计员乙",
                    "Ateng@Test2026", List.of(4000L, 60000L, 60001L)
            ));

            // 2. 通过公共 SPI 写入租户A三条真实审计记录（含三道防线、集合芯片及含冒号 TraceId）与一条无变更空提交
            String traceIdWithColon = "trace:9b:" + mode.toLowerCase() + ":1001";
            TenantContextHolder.runWithTenant(71101L, () -> UserContextHolder.runWithUser(73101L, () -> {
                MDC.put(MessageContextPropagator.MDC_TRACE_ID_KEY, traceIdWithColon);
                try {
                    // 记录 1：用户修改（PII 手机掩码 + 密码加密占位 + 角色集合增删芯片）
                    auditDiffService.record(AuditDiffCommand.builder()
                            .bizType(AuditDiffBizTypes.SYS_USER)
                            .bizName("用户")
                            .bizId("90001")
                            .bizLabel("zhangsan (张三)")
                            .operateType(OperateTypeEnum.UPDATE)
                            .addField(AuditDiffFieldSpec.sensitive(
                                    "phone", "手机号", "13800138000", "13900139000",
                                    SensitiveType.MOBILE_PHONE, 1))
                            .addField(AuditDiffFieldSpec.encrypted(
                                    "password", "登录密码", "oldPwdHash", "newPwdHash", 2))
                            .addCollection(AuditDiffCollectionSpec.of(
                                    "roleIds", "分配角色",
                                    List.of(AuditDiffLabeledValue.of("1", "旧角色")),
                                    List.of(AuditDiffLabeledValue.of("2", "新角色")),
                                    3))
                            .build());

                    // 记录 2：系统参数修改（防线 3 初始密码强制 REDACTED）
                    auditDiffService.record(AuditDiffCommand.builder()
                            .bizType(AuditDiffBizTypes.SYS_CONFIG)
                            .bizName("系统参数")
                            .bizId("90002")
                            .bizLabel("初始密码 (" + SolidConstants.INIT_PASSWORD_CONFIG_KEY + ")")
                            .operateType(OperateTypeEnum.UPDATE)
                            .addField(AuditDiffFieldSpec.of("configKey", "参数键名",
                                    SolidConstants.INIT_PASSWORD_CONFIG_KEY,
                                    SolidConstants.INIT_PASSWORD_CONFIG_KEY, 1))
                            .addField(AuditDiffFieldSpec.of("configValue", "参数键值",
                                    "MockOldInitPwd1", "MockNewInitPwd2", 2))
                            .build());

                    // 记录 3：系统参数非敏元数据后缀豁免（保留明文）
                    auditDiffService.record(AuditDiffCommand.builder()
                            .bizType(AuditDiffBizTypes.SYS_CONFIG)
                            .bizName("系统参数")
                            .bizId("90003")
                            .bizLabel("最大重试次数 (sys.login.maxRetryCount)")
                            .operateType(OperateTypeEnum.UPDATE)
                            .addField(AuditDiffFieldSpec.of("configKey", "参数键名",
                                    "sys.login.maxRetryCount", "sys.login.maxRetryCount", 1))
                            .addField(AuditDiffFieldSpec.of("configValue", "参数键值", "5", "8", 2))
                            .build());

                    // 未修改记录：禁止落库空行
                    auditDiffService.record(AuditDiffCommand.builder()
                            .bizType(AuditDiffBizTypes.SYS_POST)
                            .bizName("岗位")
                            .bizId("90004")
                            .bizLabel("未变更岗位")
                            .operateType(OperateTypeEnum.UPDATE)
                            .addField(AuditDiffFieldSpec.of("postName", "岗位名称", "架构师", "架构师", 1))
                            .build());

                    // 记录 4：跨租户观察态覆盖落入租户B（不应出现在租户A检索结果中）
                    auditDiffService.record(AuditDiffCommand.builder()
                            .bizType(AuditDiffBizTypes.SYS_USER)
                            .bizName("用户")
                            .bizId("90005")
                            .bizLabel("cross (租户B记录)")
                            .operateType(OperateTypeEnum.UPDATE)
                            .tenantIdOverride(71102L)
                            .addField(AuditDiffFieldSpec.of("nickname", "昵称", "旧B", "新B", 1))
                            .build());
                } finally {
                    MDC.remove(MessageContextPropagator.MDC_TRACE_ID_KEY);
                }
            }));

            // 等待异步旁路写库就绪（预期共 4 条：租户A 3 条 + 租户B 1 条）
            awaitCondition(() -> {
                Integer count = jdbc.queryForObject("SELECT COUNT(*) FROM ext_audit_diff", Integer.class);
                return count != null && count >= 4;
            });
            Integer totalRows = jdbc.queryForObject("SELECT COUNT(*) FROM ext_audit_diff", Integer.class);
            assertThat(totalRows).isEqualTo(4);

            MockMvc mockMvc = buildMockMvc(ctx);
            ObjectMapper mapper = ctx.getBean(ObjectMapper.class);
            String tokenA = Spec4TestFixtures.loginAndGetToken(mockMvc, mapper, "711010", "auditora", "Ateng@Test2026");
            String tokenB = Spec4TestFixtures.loginAndGetToken(mockMvc, mapper, "711020", "auditorb", "Ateng@Test2026");

            // 3. 分页查询（严禁含 items / diffItemsJson，且仅返回租户A自己的 3 条记录）
            MvcResult pageRes = mockMvc.perform(get("/admin/ext/audit-diff/page")
                            .header(ADMIN_TOKEN_HEADER, tokenA)
                            .param("keyword", "张三"))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.code").value(200))
                    .andExpect(jsonPath("$.data.total").value(1))
                    .andReturn();
            JsonNode pageFirst = mapper.readTree(pageRes.getResponse().getContentAsString(StandardCharsets.UTF_8))
                    .path("data").path("records").get(0);
            assertThat(pageFirst.has("diffItemsJson")).isFalse();
            assertThat(pageFirst.has("items")).isFalse();
            String userDiffId = pageFirst.path("id").asText();

            // 4. 单条详情查询：验证 PII 掩码、密码占位及 rawValue 置空、集合芯片归并、防跨租户 IDOR 121001
            MvcResult userDetailRes = mockMvc.perform(get("/admin/ext/audit-diff/" + userDiffId)
                            .header(ADMIN_TOKEN_HEADER, tokenA))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.code").value(200))
                    .andReturn();
            JsonNode detailItems = mapper.readTree(userDetailRes.getResponse().getContentAsString(StandardCharsets.UTF_8))
                    .path("data").path("items");
            assertThat(detailItems).hasSize(3);
            assertThat(detailItems.get(0).path("protectionMode").asText()).isEqualTo("MASKED");
            assertThat(detailItems.get(0).path("newRawValue").asText()).doesNotContain("13900139000");
            assertThat(detailItems.get(1).path("protectionMode").asText()).isEqualTo("ENCRYPTED");
            assertThat(detailItems.get(1).path("oldRawValue").isNull()).isTrue();
            assertThat(detailItems.get(1).path("newRawValue").isNull()).isTrue();
            assertThat(detailItems.get(1).path("newDisplayValue").asText()).isEqualTo("***[ENCRYPTED_CHANGED]");
            assertThat(detailItems.get(2).path("fieldPath").asText()).isEqualTo("roleIds");
            assertThat(detailItems.get(2).path("addedItems").get(0).asText()).isEqualTo("新角色");
            assertThat(detailItems.get(2).path("removedItems").get(0).asText()).isEqualTo("旧角色");

            // 租户 B 访问租户 A 记录必须抛出 121001 防越权
            mockMvc.perform(get("/admin/ext/audit-diff/" + userDiffId).header(ADMIN_TOKEN_HEADER, tokenB))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.code").value(ExtAuditDiffResultCode.AUDIT_DIFF_NOT_FOUND.getCode()));

            // 5. 按 TraceId 聚合查询（含冒号合法字符 + limit=2 触发 truncated + 空结果返回 + 非法 TraceId 121004）
            MvcResult traceRes = mockMvc.perform(get("/admin/ext/audit-diff/by-trace")
                            .header(ADMIN_TOKEN_HEADER, tokenA)
                            .param("traceId", traceIdWithColon)
                            .param("limit", "2"))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.code").value(200))
                    .andExpect(jsonPath("$.data.totalCount").value(3))
                    .andExpect(jsonPath("$.data.truncated").value(true))
                    .andExpect(jsonPath("$.data.records.length()").value(2))
                    .andReturn();
            assertThat(traceRes.getResponse().getContentAsString(StandardCharsets.UTF_8))
                    .doesNotContain("MockOldInitPwd1", "MockNewInitPwd2");

            MvcResult fullTraceRes = mockMvc.perform(get("/admin/ext/audit-diff/by-trace")
                            .header(ADMIN_TOKEN_HEADER, tokenA)
                            .param("traceId", traceIdWithColon)
                            .param("limit", "10"))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.code").value(200))
                    .andExpect(jsonPath("$.data.totalCount").value(3))
                    .andReturn();
            JsonNode traceRecords = mapper.readTree(fullTraceRes.getResponse().getContentAsString(StandardCharsets.UTF_8))
                    .path("data").path("records");
            assertThat(traceRecords).hasSize(3);
            JsonNode userTraceRec = findTraceRecordByBizId(traceRecords, "90001");
            JsonNode redactedConfigRec = findTraceRecordByBizId(traceRecords, "90002");
            JsonNode plainConfigRec = findTraceRecordByBizId(traceRecords, "90003");
            assertThat(userTraceRec.path("items").get(0).path("protectionMode").asText()).isEqualTo("MASKED");
            assertThat(redactedConfigRec.path("items").get(0).path("protectionMode").asText()).isEqualTo("REDACTED");
            assertThat(redactedConfigRec.path("items").get(0).path("newDisplayValue").asText()).isEqualTo("***[PROTECTED]");
            assertThat(plainConfigRec.path("items").get(0).path("protectionMode").asText()).isEqualTo("NONE");
            assertThat(plainConfigRec.path("items").get(0).path("newDisplayValue").asText()).isEqualTo("8");

            mockMvc.perform(get("/admin/ext/audit-diff/by-trace")
                            .header(ADMIN_TOKEN_HEADER, tokenA)
                            .param("traceId", "non-existent:trace"))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.code").value(200))
                    .andExpect(jsonPath("$.data.totalCount").value(0))
                    .andExpect(jsonPath("$.data.records").isEmpty());

            mockMvc.perform(get("/admin/ext/audit-diff/by-trace")
                            .header(ADMIN_TOKEN_HEADER, tokenA)
                            .param("traceId", "invalid$trace"))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.code").value(ExtAuditDiffResultCode.AUDIT_DIFF_TRACE_ID_INVALID.getCode()));

            // 6. 时间范围校验 121002 & biz-types 聚合 10 项 + 自定义 1 项
            mockMvc.perform(get("/admin/ext/audit-diff/page")
                            .header(ADMIN_TOKEN_HEADER, tokenA)
                            .param("beginTime", "2026-12-20 00:00:00")
                            .param("endTime", "2026-12-10 00:00:00"))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.code").value(ExtAuditDiffResultCode.AUDIT_DIFF_TIME_RANGE_INVALID.getCode()));

            mockMvc.perform(get("/admin/ext/audit-diff/biz-types")
                            .header(ADMIN_TOKEN_HEADER, tokenA))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.code").value(200))
                    .andExpect(jsonPath("$.data.length()").value(11));
        }
    }

    private static ConfigurableApplicationContext startContext(String dbUrl, boolean enabled, boolean multiTenant) {
        return new SpringApplicationBuilder(SolidApplication.class, StubBizTypeConfig.class)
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
                        "--ateng.solid.ext.audit-diff.enabled=" + enabled
                );
    }

    private static MockMvc buildMockMvc(ConfigurableApplicationContext ctx) {
        WebApplicationContext wac = (WebApplicationContext) ctx;
        DefaultMockMvcBuilder builder = MockMvcBuilders.webAppContextSetup(wac);
        new SpringBootMockMvcBuilderCustomizer(wac).customize(builder);
        return builder.build();
    }

    private static JsonNode findTraceRecordByBizId(JsonNode records, String bizId) {
        for (JsonNode record : records) {
            if (bizId.equals(record.path("bizId").asText())) {
                return record;
            }
        }
        throw new AssertionError("未在 by-trace 结果中找到 bizId=" + bizId);
    }

    private static void awaitCondition(BooleanSupplier condition) throws InterruptedException {
        long deadline = System.currentTimeMillis() + 5000L;
        while (System.currentTimeMillis() < deadline) {
            if (condition.getAsBoolean()) {
                return;
            }
            Thread.sleep(50L);
        }
    }

    @TestConfiguration(proxyBeanMethods = false)
    static class StubBizTypeConfig {

        @Bean
        AuditDiffBizTypeProvider customAuditDiffBizTypeProvider() {
            return () -> Map.of("biz_demo_order", "演示订单");
        }
    }
}
