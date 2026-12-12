package io.github.atengk.solid;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.github.atengk.boot.core.context.TenantContextHolder;
import io.github.atengk.boot.core.context.UserContextHolder;
import io.github.atengk.boot.core.spi.TenantIgnoreTableProvider;
import io.github.atengk.boot.flyway.spi.FlywayModuleRegistration;
import io.github.atengk.boot.mybatisplus.context.DataPermissionContextHolder;
import io.github.atengk.solid.common.spi.extension.SolidExtensionDescriptor;
import io.github.atengk.solid.ext.screen.entity.ExtScreenShare;
import io.github.atengk.solid.ext.screen.mapper.ExtScreenShareMapper;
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
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * 实时数据大屏扩展（{@code ext-screen}）关闭零装配、H2 MySQL/PostgreSQL 双库独立 Flyway 迁移、
 * {@code 56000 ~ 56007} 菜单种子、管理端全生命周期与物理双列隔离端到端集成测试。
 *
 * @author Ateng
 * @since 2026-12-12
 */
class ExtScreenLifecycleAndApiIntegrationTest {

    private static final String ADMIN_TOKEN_HEADER = "satoken-admin";

    @AfterEach
    void clearContexts() {
        TenantContextHolder.clear();
        UserContextHolder.clear();
        DataPermissionContextHolder.clear();
        MDC.clear();
    }

    @Test
    @DisplayName("默认关闭态（enabled=false）下零装配、零建表、零菜单种子且后台接口未挂载")
    void shouldStayCompletelyAbsentWhenDisabled() throws Exception {
        String dbUrl = "jdbc:h2:mem:ext_screen_off_" + System.nanoTime()
                + ";MODE=MySQL;DATABASE_TO_LOWER=TRUE;DB_CLOSE_DELAY=-1";
        try (ConfigurableApplicationContext ctx = startContext(dbUrl, false, false, false)) {
            assertThat(ctx.getBeansOfType(SolidExtensionDescriptor.class).values())
                    .extracting(SolidExtensionDescriptor::getExtensionId)
                    .doesNotContain("screen");
            assertThat(ctx.getBeansOfType(FlywayModuleRegistration.class))
                    .doesNotContainKey("extScreenFlywayRegistration");
            assertThat(ctx.containsBean("screenAdminController")).isFalse();

            JdbcTemplate jdbc = ctx.getBean(JdbcTemplate.class);
            Integer tableCount = jdbc.queryForObject(
                    "SELECT COUNT(*) FROM INFORMATION_SCHEMA.TABLES WHERE LOWER(TABLE_NAME) IN "
                            + "('ext_screen', 'ext_screen_share', 'flyway_schema_history_ext_screen')",
                    Integer.class
            );
            Integer menuCount = jdbc.queryForObject(
                    "SELECT COUNT(*) FROM sys_menu WHERE id BETWEEN 56000 AND 56007",
                    Integer.class
            );
            assertThat(tableCount).isZero();
            assertThat(menuCount).isZero();

            MockMvc mockMvc = buildMockMvc(ctx);
            ObjectMapper mapper = ctx.getBean(ObjectMapper.class);
            String token = Spec4TestFixtures.loginAsSuperAdmin(mockMvc, mapper);
            mockMvc.perform(get("/admin/ext/screen/page").header(ADMIN_TOKEN_HEADER, token))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.code").value(404));
        }
    }

    @Test
    @DisplayName("demo-metrics-enabled=false 时不应注册 4 项内置演示指标")
    void shouldNotRegisterDemoMetricsWhenDemoToggleDisabled() throws Exception {
        String dbUrl = "jdbc:h2:mem:ext_screen_no_demo_" + System.nanoTime()
                + ";MODE=MySQL;DATABASE_TO_LOWER=TRUE;DB_CLOSE_DELAY=-1";
        try (ConfigurableApplicationContext ctx = startContext(dbUrl, true, false, false)) {
            MockMvc mockMvc = buildMockMvc(ctx);
            ObjectMapper mapper = ctx.getBean(ObjectMapper.class);
            String token = Spec4TestFixtures.loginAsSuperAdmin(mockMvc, mapper);
            mockMvc.perform(get("/admin/ext/screen/metrics").header(ADMIN_TOKEN_HEADER, token))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.code").value(200))
                    .andExpect(jsonPath("$.data").isEmpty());
        }
    }

    @ParameterizedTest(name = "enabled=true 双库模式：{0}")
    @ValueSource(strings = {"MySQL", "PostgreSQL"})
    @DisplayName("开启态完整执行双库迁移建表、管理端全量生命周期、物理双列隔离、mode=draft 权鉴与级联删除")
    void shouldExecuteFullLifecycleAndApiInDualDialects(String mode) throws Exception {
        String dbUrl = "jdbc:h2:mem:ext_screen_" + mode.toLowerCase() + "_" + System.nanoTime()
                + ";MODE=" + mode + ";DATABASE_TO_LOWER=TRUE;DB_CLOSE_DELAY=-1";
        try (ConfigurableApplicationContext ctx = startContext(dbUrl, true, true, true)) {
            assertThat(ctx.getBeansOfType(SolidExtensionDescriptor.class).values())
                    .anySatisfy(descriptor -> {
                        assertThat(descriptor.getExtensionId()).isEqualTo("screen");
                        assertThat(descriptor.exposeBeforeLogin()).isFalse();
                        assertThat(descriptor.isMonolithOnlyForFrontend()).isFalse();
                        assertThat(descriptor.isTenantPackageGated()).isTrue();
                    });
            assertThat(ctx.getBeansOfType(FlywayModuleRegistration.class))
                    .containsKey("extScreenFlywayRegistration");

            Set<String> ignoredTables = new HashSet<>();
            for (TenantIgnoreTableProvider provider : ctx.getBeansOfType(TenantIgnoreTableProvider.class).values()) {
                ignoredTables.addAll(provider.getIgnoreTables());
            }
            assertThat(ignoredTables).doesNotContain("ext_screen", "ext_screen_share");

            JdbcTemplate jdbc = ctx.getBean(JdbcTemplate.class);
            Integer tableCount = jdbc.queryForObject(
                    "SELECT COUNT(*) FROM INFORMATION_SCHEMA.TABLES WHERE LOWER(TABLE_NAME) IN "
                            + "('ext_screen', 'ext_screen_share', 'flyway_schema_history_ext_screen')",
                    Integer.class
            );
            Integer menuCount = jdbc.queryForObject(
                    "SELECT COUNT(*) FROM sys_menu WHERE id BETWEEN 56000 AND 56007 AND platform_only = 0",
                    Integer.class
            );
            assertThat(tableCount).isEqualTo(3);
            assertThat(menuCount).isEqualTo(8);

            // 1. 种子全功能大屏管理员与仅持 ext:screen:list 只读用户的多租户测试数据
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
                            9901L, "大屏租户套餐", 9910L, "T9910", "大屏测试租户",
                            9920L, "大屏全权限管理员", "screen_tenant_admin", 9930L,
                            "screen_admin_user", "大屏设计师", "Ateng@9901",
                            List.of(1000L, 2000L, 56000L, 56001L, 56002L, 56003L, 56004L, 56005L, 56006L, 56007L)
                    )
            );
            Spec4TestFixtures.seedTenantWithUser(
                    mappers,
                    new Spec4TestFixtures.TenantSeed(
                            9902L, "大屏只读套餐", 9911L, "T9911", "大屏只读租户",
                            9921L, "大屏只读观众", "screen_viewer", 9931L,
                            "screen_viewer_user", "只读观众", "Ateng@9902",
                            List.of(1000L, 2000L, 56000L, 56001L)
                    )
            );

            MockMvc mockMvc = buildMockMvc(ctx);
            ObjectMapper mapper = ctx.getBean(ObjectMapper.class);
            String tenantToken = Spec4TestFixtures.loginAndGetToken(
                    mockMvc, mapper, "T9910", "screen_admin_user", "Ateng@9901"
            );

            // 2. 白名单指标目录（4 项演示指标）与默认模板
            mockMvc.perform(get("/admin/ext/screen/metrics").header(ADMIN_TOKEN_HEADER, tenantToken))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.code").value(200))
                    .andExpect(jsonPath("$.data[0].metrics.length()").value(4));

            MvcResult tplResult = mockMvc.perform(get("/admin/ext/screen/templates/default")
                            .header(ADMIN_TOKEN_HEADER, tenantToken))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.code").value(200))
                    .andExpect(jsonPath("$.data.widgets.length()").value(9))
                    .andReturn();
            JsonNode templateNode = mapper.readTree(tplResult.getResponse().getContentAsString(StandardCharsets.UTF_8))
                    .path("data");

            // 3. 新建大屏（套用预设模板）
            String createBody = mapper.writeValueAsString(Map.of(
                    "screenName", "运营监控总览",
                    "screenCode", "ops-overview",
                    "description", "核心生产驾驶舱",
                    "applyDefaultTemplate", true
            ));
            MvcResult createRes = mockMvc.perform(post("/admin/ext/screen")
                            .header(ADMIN_TOKEN_HEADER, tenantToken)
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(createBody))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.code").value(200))
                    .andExpect(jsonPath("$.data.status").value("DRAFT"))
                    .andExpect(jsonPath("$.data.draftVersion").value(1))
                    .andExpect(jsonPath("$.data.publishedVersion").value(0))
                    .andReturn();
            long screenId = mapper.readTree(createRes.getResponse().getContentAsString(StandardCharsets.UTF_8))
                    .path("data").path("id").asLong();
            int versionAfterCreate = mapper.readTree(createRes.getResponse().getContentAsString(StandardCharsets.UTF_8))
                    .path("data").path("version").asInt();

            // 未发布时放弃草稿应返回 117018；mode=published 应返回 117003
            mockMvc.perform(post("/admin/ext/screen/" + screenId + "/draft/discard")
                            .header(ADMIN_TOKEN_HEADER, tenantToken))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.code").value(117018));
            mockMvc.perform(get("/admin/ext/screen/" + screenId + "/runtime")
                            .param("mode", "published")
                            .header(ADMIN_TOKEN_HEADER, tenantToken))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.code").value(117003));

            // 4. 编辑元信息并验证过期乐观锁版本号触发 117020
            String staleUpdate = mapper.writeValueAsString(Map.of(
                    "screenName", "旧版本冲突提交",
                    "version", versionAfterCreate + 99
            ));
            mockMvc.perform(put("/admin/ext/screen/" + screenId)
                            .header(ADMIN_TOKEN_HEADER, tenantToken)
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(staleUpdate))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.code").value(117020));

            String validUpdate = mapper.writeValueAsString(Map.of(
                    "screenName", "运营监控总览-V2",
                    "description", "更新后描述",
                    "version", versionAfterCreate
            ));
            MvcResult updateRes = mockMvc.perform(put("/admin/ext/screen/" + screenId)
                            .header(ADMIN_TOKEN_HEADER, tenantToken)
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(validUpdate))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.code").value(200))
                    .andExpect(jsonPath("$.data.screenName").value("运营监控总览-V2"))
                    .andReturn();
            int versionAfterUpdate = mapper.readTree(updateRes.getResponse().getContentAsString(StandardCharsets.UTF_8))
                    .path("data").path("version").asInt();

            // 5. 发布 -> 修改草稿（确认已发布快照不被覆盖） -> 放弃草稿还原
            MvcResult pubRes = mockMvc.perform(post("/admin/ext/screen/" + screenId + "/publish")
                            .header(ADMIN_TOKEN_HEADER, tenantToken)
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(mapper.writeValueAsString(Map.of("version", versionAfterUpdate))))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.code").value(200))
                    .andExpect(jsonPath("$.data.status").value("PUBLISHED"))
                    .andExpect(jsonPath("$.data.publishedVersion").value(1))
                    .andReturn();
            int versionAfterPub = mapper.readTree(pubRes.getResponse().getContentAsString(StandardCharsets.UTF_8))
                    .path("data").path("version").asInt();

            JsonNode modifiedDraft = templateNode.deepCopy();
            ((com.fasterxml.jackson.databind.node.ObjectNode) modifiedDraft.path("canvas"))
                    .put("subtitle", "草稿实验副标题");
            mockMvc.perform(put("/admin/ext/screen/" + screenId + "/draft")
                            .header(ADMIN_TOKEN_HEADER, tenantToken)
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(mapper.writeValueAsString(Map.of(
                                    "draftSchema", modifiedDraft,
                                    "version", versionAfterPub
                            ))))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.code").value(200))
                    .andExpect(jsonPath("$.data.draftVersion").value(2))
                    .andExpect(jsonPath("$.data.publishedVersion").value(1))
                    .andExpect(jsonPath("$.data.hasUnpublishedChanges").value(true))
                    .andExpect(jsonPath("$.data.draftSchema.canvas.subtitle").value("草稿实验副标题"))
                    .andExpect(jsonPath("$.data.publishedSchema.canvas.subtitle").value("实时业务监测驾驶舱"));

            mockMvc.perform(get("/admin/ext/screen/page")
                            .param("screenCode", "ops-overview")
                            .header(ADMIN_TOKEN_HEADER, tenantToken))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.code").value(200))
                    .andExpect(jsonPath("$.data.records[0].hasUnpublishedChanges").value(true));

            mockMvc.perform(post("/admin/ext/screen/" + screenId + "/draft/discard")
                            .header(ADMIN_TOKEN_HEADER, tenantToken))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.code").value(200))
                    .andExpect(jsonPath("$.data.draftVersion").value(1))
                    .andExpect(jsonPath("$.data.hasUnpublishedChanges").value(false))
                    .andExpect(jsonPath("$.data.draftSchema.canvas.subtitle").value("实时业务监测驾驶舱"));

            // 6. 运行态详情与首帧快照 + 预览 + mode=draft 越权阻断
            mockMvc.perform(get("/admin/ext/screen/" + screenId + "/runtime")
                            .param("mode", "published")
                            .header(ADMIN_TOKEN_HEADER, tenantToken))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.code").value(200))
                    .andExpect(jsonPath("$.data.groupId").value("screen:9910:" + screenId + ":published"));

            mockMvc.perform(post("/admin/ext/screen/" + screenId + "/metrics/snapshot")
                            .param("mode", "published")
                            .header(ADMIN_TOKEN_HEADER, tenantToken))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.code").value(200))
                    .andExpect(jsonPath("$.data.items.length()").value(9));

            mockMvc.perform(post("/admin/ext/screen/metrics/preview")
                            .header(ADMIN_TOKEN_HEADER, tenantToken)
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(mapper.writeValueAsString(Map.of(
                                    "widgetKey", "preview-1",
                                    "metricCode", "demo.realtime_kpi",
                                    "params", Map.of("scope", "core")
                            ))))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.code").value(200))
                    .andExpect(jsonPath("$.data[0].metricCode").value("demo.realtime_kpi"));

            // 只读用户仅能看自己租户下的已发布屏，尝试 mode=draft 必须被 ext:screen:design 拦截
            String viewerToken = Spec4TestFixtures.loginAndGetToken(
                    mockMvc, mapper, "T9911", "screen_viewer_user", "Ateng@9902"
            );
            mockMvc.perform(get("/admin/ext/screen/1/runtime")
                            .param("mode", "draft")
                            .header(ADMIN_TOKEN_HEADER, viewerToken))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.code").value(403));

            // 7. 脱敏导出/导入与下线/重发流转
            MvcResult exportRes = mockMvc.perform(get("/admin/ext/screen/" + screenId + "/export")
                            .header(ADMIN_TOKEN_HEADER, tenantToken))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.code").value(200))
                    .andExpect(jsonPath("$.data.format").value("ateng-solid-screen"))
                    .andReturn();
            String exportJson = exportRes.getResponse().getContentAsString(StandardCharsets.UTF_8);
            JsonNode exportedData = mapper.readTree(exportJson).path("data");
            assertThat(exportedData.has("id")).isFalse();
            assertThat(exportedData.has("tenantId")).isFalse();

            mockMvc.perform(post("/admin/ext/screen/import")
                            .header(ADMIN_TOKEN_HEADER, tenantToken)
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(mapper.writeValueAsString(Map.of(
                                    "format", "ateng-solid-screen",
                                    "screenName", "导入克隆大屏",
                                    "screenCode", "ops-overview-clone",
                                    "schema", exportedData.path("schema")
                            ))))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.code").value(200))
                    .andExpect(jsonPath("$.data.status").value("DRAFT"));

            mockMvc.perform(post("/admin/ext/screen/" + screenId + "/offline")
                            .header(ADMIN_TOKEN_HEADER, tenantToken))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.code").value(200))
                    .andExpect(jsonPath("$.data.status").value("OFFLINE"));
            mockMvc.perform(get("/admin/ext/screen/" + screenId + "/runtime")
                            .param("mode", "published")
                            .header(ADMIN_TOKEN_HEADER, tenantToken))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.code").value(117004));
            mockMvc.perform(post("/admin/ext/screen/" + screenId + "/publish")
                            .header(ADMIN_TOKEN_HEADER, tenantToken))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.code").value(200))
                    .andExpect(jsonPath("$.data.status").value("PUBLISHED"));

            // 8. 级联逻辑删除大屏与关联分享
            ExtScreenShareMapper shareMapper = ctx.getBean(ExtScreenShareMapper.class);
            ExtScreenShare share = new ExtScreenShare();
            share.setTenantId(9910L);
            share.setScreenId(screenId);
            share.setShareName("大厅投屏");
            share.setTokenHash("0123456789abcdef0123456789abcdef0123456789abcdef0123456789abcdef");
            share.setTokenPrefix("scr_0123****");
            share.setPasscodeRequired(0);
            share.setRevoked(0);
            TenantContextHolder.runWithTenant(9910L, () -> shareMapper.insert(share));

            mockMvc.perform(delete("/admin/ext/screen/" + screenId)
                            .header(ADMIN_TOKEN_HEADER, tenantToken))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.code").value(200));

            Long remainingShares = jdbc.queryForObject(
                    "SELECT COUNT(*) FROM ext_screen_share WHERE screen_id = ? AND deleted = 0",
                    Long.class,
                    screenId
            );
            assertThat(remainingShares).isZero();
        }
    }

    private static ConfigurableApplicationContext startContext(
            String dbUrl,
            boolean enabled,
            boolean demoMetricsEnabled,
            boolean multiTenant
    ) {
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
                        "--ateng.solid.ext.screen.enabled=" + enabled,
                        "--ateng.solid.ext.screen.demo-metrics-enabled=" + demoMetricsEnabled
                );
    }

    private static MockMvc buildMockMvc(ConfigurableApplicationContext ctx) {
        WebApplicationContext wac = (WebApplicationContext) ctx;
        DefaultMockMvcBuilder builder = MockMvcBuilders.webAppContextSetup(wac);
        new SpringBootMockMvcBuilderCustomizer(wac).customize(builder);
        return builder.build();
    }
}
