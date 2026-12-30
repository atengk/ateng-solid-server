package io.github.atengk.solid;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.github.atengk.boot.core.context.TenantContextHolder;
import io.github.atengk.boot.core.context.UserContextHolder;
import io.github.atengk.boot.core.spi.TenantIgnoreTableProvider;
import io.github.atengk.boot.flyway.spi.FlywayModuleRegistration;
import io.github.atengk.boot.mybatisplus.context.DataPermissionContextHolder;
import io.github.atengk.solid.common.spi.extension.SolidExtensionDescriptor;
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
import org.springframework.context.ConfigurableApplicationContext;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;

import java.nio.charset.StandardCharsets;
import java.util.Base64;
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
 * 跨平台桌面端扩展（{@code ext-desktop}）单开关零装配、H2 MySQL/PostgreSQL 双库 Flyway {@code 280} 迁移、
 * {@code 68000~68204} 菜单种子、平台发版守卫及 Tauri v2 原生更新清单/三态策略单体集成测试。
 *
 * @author Ateng
 * @since 2026-12-30
 */
class ExtDesktopLifecycleAndApiIntegrationTest {

    private static final String VALID_ED25519_SIGNATURE = Base64.getEncoder().encodeToString(
            "untrusted comment: minisign signature from tauri ci\nRWQf6LRCGA9i53mlYecO4IzT51TGPpvW".getBytes(StandardCharsets.UTF_8)
    );

    @AfterEach
    void clearContexts() {
        TenantContextHolder.clear();
        UserContextHolder.clear();
        DataPermissionContextHolder.clear();
        MDC.clear();
    }

    @Test
    @DisplayName("默认关闭态（enabled=false）下零装配、零建表、零菜单种子且接口返回 404")
    void shouldStayCompletelyAbsentWhenDisabled() throws Exception {
        String dbUrl = "jdbc:h2:mem:ext_desktop_off_" + System.nanoTime()
                + ";MODE=MySQL;DATABASE_TO_LOWER=TRUE;DB_CLOSE_DELAY=-1";
        try (ConfigurableApplicationContext ctx = startContext(dbUrl, false, false)) {
            assertThat(ctx.getBeansOfType(SolidExtensionDescriptor.class).values())
                    .extracting(SolidExtensionDescriptor::getExtensionId)
                    .doesNotContain("desktop");
            assertThat(ctx.getBeansOfType(FlywayModuleRegistration.class))
                    .doesNotContainKey("extDesktopFlywayRegistration");
            assertThat(ctx.containsBean("desktopReleaseAdminController")).isFalse();
            assertThat(ctx.containsBean("desktopUpdatePublicController")).isFalse();

            JdbcTemplate jdbc = ctx.getBean(JdbcTemplate.class);
            Integer tableCount = jdbc.queryForObject(
                    "SELECT COUNT(*) FROM INFORMATION_SCHEMA.TABLES WHERE LOWER(TABLE_NAME) IN "
                            + "('ext_desktop_release', 'ext_desktop_device', 'flyway_schema_history_ext_desktop')",
                    Integer.class
            );
            Integer menuSeedCount = jdbc.queryForObject(
                    "SELECT COUNT(*) FROM sys_menu WHERE id BETWEEN 68000 AND 68204",
                    Integer.class
            );
            assertThat(tableCount).isZero();
            assertThat(menuSeedCount).isZero();

            MockMvc mockMvc = Spec4TestFixtures.buildMockMvc(ctx);
            ObjectMapper mapper = ctx.getBean(ObjectMapper.class);
            String token = Spec4TestFixtures.loginAsSuperAdmin(mockMvc, mapper);
            mockMvc.perform(get("/admin/ext/desktop/releases/page").header("satoken-admin", token))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.code").value(404));
        }
    }

    @ParameterizedTest(name = "enabled=true 双库模式：{0}")
    @ValueSource(strings = {"MySQL", "PostgreSQL"})
    @DisplayName("开启态完成双库迁移、菜单种子隔离、平台发版 CRUD、已发布禁删与 Tauri 原生更新/三态策略闭环")
    void shouldExecuteReleaseLifecycleAndTauriUpdaterProtocolInDualDialects(String mode) throws Exception {
        String dbUrl = "jdbc:h2:mem:ext_desktop_" + mode.toLowerCase() + "_" + System.nanoTime()
                + ";MODE=" + mode + ";DATABASE_TO_LOWER=TRUE;DB_CLOSE_DELAY=-1";
        try (ConfigurableApplicationContext ctx = startContext(dbUrl, true, true)) {
            // 1. 验证扩展描述符（非套餐门控）、独立 Flyway 280 与全局表忽略登记
            SolidExtensionDescriptor descriptor = ctx.getBeansOfType(SolidExtensionDescriptor.class).values().stream()
                    .filter(item -> "desktop".equals(item.getExtensionId()))
                    .findFirst()
                    .orElseThrow();
            assertThat(descriptor.isTenantPackageGated()).isFalse();
            assertThat(descriptor.exposeBeforeLogin()).isFalse();
            assertThat(ctx.getBeansOfType(FlywayModuleRegistration.class))
                    .containsKey("extDesktopFlywayRegistration");

            Set<String> ignoredTables = new HashSet<>();
            for (TenantIgnoreTableProvider provider : ctx.getBeansOfType(TenantIgnoreTableProvider.class).values()) {
                ignoredTables.addAll(provider.getIgnoreTables());
            }
            assertThat(ignoredTables).contains("ext_desktop_release");
            assertThat(ignoredTables).doesNotContain("ext_desktop_device");

            JdbcTemplate jdbc = ctx.getBean(JdbcTemplate.class);
            Integer releasePlatformMenus = jdbc.queryForObject(
                    "SELECT COUNT(*) FROM sys_menu WHERE id BETWEEN 68100 AND 68105 AND platform_only = 1",
                    Integer.class
            );
            Integer deviceTenantMenus = jdbc.queryForObject(
                    "SELECT COUNT(*) FROM sys_menu WHERE id IN (68000, 68200, 68201, 68202, 68203, 68204) AND platform_only = 0",
                    Integer.class
            );
            assertThat(releasePlatformMenus).isEqualTo(6);
            assertThat(deviceTenantMenus).isEqualTo(6);

            // 2. 种子普通业务租户，验证非平台租户调版本管理抛 129013 且 /admin/auth/info 仍获授 desktop（isTenantPackageGated=false）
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
                            9801L, "基础租户套餐", 9810L, "T9810", "桌面演示租户",
                            9820L, "租户管理员", "tenant_admin", 9830L,
                            "tenant_dt_admin", "租户运维", "Ateng@9801",
                            List.of(68000L, 68100L, 68101L, 68200L, 68201L)
                    )
            );

            MockMvc mockMvc = Spec4TestFixtures.buildMockMvc(ctx);
            ObjectMapper mapper = ctx.getBean(ObjectMapper.class);
            String superToken = Spec4TestFixtures.loginAsSuperAdmin(mockMvc, mapper);
            String tenantToken = Spec4TestFixtures.loginAndGetToken(
                    mockMvc, mapper, "T9810", "tenant_dt_admin", "Ateng@9801"
            );

            mockMvc.perform(get("/admin/auth/info").header("satoken-admin", tenantToken))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.code").value(200))
                    .andExpect(jsonPath("$.data.enabledExtensions").value(org.hamcrest.Matchers.hasItem("desktop")));

            mockMvc.perform(get("/admin/ext/desktop/releases/page").header("satoken-admin", tenantToken))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.code").value(129013));

            // 3. 无已发布记录时公开更新返回裸 HTTP 204，/policy 返回 UP_TO_DATE
            mockMvc.perform(get("/public/ext/desktop/updates/stable/windows/x86_64/1.0.0"))
                    .andExpect(status().isNoContent());

            mockMvc.perform(get("/public/ext/desktop/updates/stable/windows/x86_64/1.0.0/policy"))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.code").value(200))
                    .andExpect(jsonPath("$.data.updateType").value("UP_TO_DATE"))
                    .andExpect(jsonPath("$.data.forceUpdate").value(false));

            // 4. 校验非法参数：明文 HTTP 下载地址 129005、非法 SemVer 129002
            String httpUrlBody = mapper.writeValueAsString(Map.of(
                    "channel", "stable",
                    "target", "windows",
                    "arch", "x86_64",
                    "version", "1.2.0",
                    "downloadUrl", "http://download.internal.local/desktop-1.2.0.exe",
                    "signature", VALID_ED25519_SIGNATURE
            ));
            mockMvc.perform(post("/admin/ext/desktop/releases")
                            .header("satoken-admin", superToken)
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(httpUrlBody))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.code").value(129005));

            String badSemVerBody = mapper.writeValueAsString(Map.of(
                    "channel", "stable",
                    "target", "windows",
                    "arch", "x86_64",
                    "version", "v1.2.0",
                    "downloadUrl", "https://download.internal.local/desktop-1.2.0.exe",
                    "signature", VALID_ED25519_SIGNATURE
            ));
            mockMvc.perform(post("/admin/ext/desktop/releases")
                            .header("satoken-admin", superToken)
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(badSemVerBody))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.code").value(129002));

            // 5. 创建并发布 1.2.0（status=0）与 1.10.0（先草稿再发布，验证 SemVer 1.10.0 > 1.2.0 且 minSupported=1.5.0）
            String v120Body = mapper.writeValueAsString(Map.of(
                    "channel", "stable",
                    "target", "windows",
                    "arch", "x86_64",
                    "version", "1.2.0",
                    "minSupportedVersion", "1.0.0",
                    "downloadUrl", "https://releases.example.com/desktop-1.2.0-x64.nsis.zip",
                    "signature", VALID_ED25519_SIGNATURE,
                    "releaseNotes", "基础版本",
                    "status", 0
            ));
            MvcResult created120 = mockMvc.perform(post("/admin/ext/desktop/releases")
                            .header("satoken-admin", superToken)
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(v120Body))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.code").value(200))
                    .andExpect(jsonPath("$.data.status").value(0))
                    .andExpect(jsonPath("$.data.publishTime").isNotEmpty())
                    .andReturn();
            String id120 = mapper.readTree(created120.getResponse().getContentAsString(StandardCharsets.UTF_8))
                    .path("data").path("id").asText();

            // 同元组重复版本号返回 129003
            mockMvc.perform(post("/admin/ext/desktop/releases")
                            .header("satoken-admin", superToken)
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(v120Body))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.code").value(129003));

            // 已发布版本禁止直接删除（129004）
            mockMvc.perform(delete("/admin/ext/desktop/releases/" + id120).header("satoken-admin", superToken))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.code").value(129004));

            // 新增 1.10.0 草稿（缺省 status=1），编辑并发布
            String v1100Draft = mapper.writeValueAsString(Map.of(
                    "channel", "stable",
                    "target", "windows",
                    "arch", "x86_64",
                    "version", "1.10.0",
                    "minSupportedVersion", "1.5.0",
                    "downloadUrl", "https://10.12.8.10/releases/desktop-1.10.0-x64.nsis.zip",
                    "signature", VALID_ED25519_SIGNATURE,
                    "releaseNotes", "支持离线便签同步与冲突副本"
            ));
            MvcResult created1100 = mockMvc.perform(post("/admin/ext/desktop/releases")
                            .header("satoken-admin", superToken)
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(v1100Draft))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.code").value(200))
                    .andExpect(jsonPath("$.data.status").value(1))
                    .andReturn();
            String id1100 = mapper.readTree(created1100.getResponse().getContentAsString(StandardCharsets.UTF_8))
                    .path("data").path("id").asText();

            mockMvc.perform(put("/admin/ext/desktop/releases/" + id1100 + "/status")
                            .header("satoken-admin", superToken)
                            .contentType(MediaType.APPLICATION_JSON)
                            .content("{\"status\":0}"))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.code").value(200))
                    .andExpect(jsonPath("$.data.status").value(0));

            // 6. 验证 Tauri v2 原生裸 JSON 清单（1.2.0 升级至 1.10.0，不含 Result 外壳；1.10.0 返回 204）
            MvcResult manifestRes = mockMvc.perform(get("/public/ext/desktop/updates/stable/windows/x86_64/1.2.0"))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.version").value("1.10.0"))
                    .andExpect(jsonPath("$.notes").value("支持离线便签同步与冲突副本"))
                    .andExpect(jsonPath("$.url").value("https://10.12.8.10/releases/desktop-1.10.0-x64.nsis.zip"))
                    .andExpect(jsonPath("$.signature").value(VALID_ED25519_SIGNATURE))
                    .andExpect(jsonPath("$.pub_date").isString())
                    .andReturn();
            JsonNode manifestJson = mapper.readTree(manifestRes.getResponse().getContentAsString(StandardCharsets.UTF_8));
            assertThat(manifestJson.has("code")).isFalse();
            assertThat(manifestJson.path("pub_date").asText()).endsWith("Z");

            mockMvc.perform(get("/public/ext/desktop/updates/stable/windows/x86_64/1.10.0"))
                    .andExpect(status().isNoContent());

            // 7. 验证 /policy 三态裁决：1.2.0(<1.5.0)=FORCE、1.6.0(<1.10.0)=OPTIONAL、1.10.0=UP_TO_DATE
            mockMvc.perform(get("/public/ext/desktop/updates/stable/windows/x86_64/1.2.0/policy"))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.data.updateType").value("FORCE"))
                    .andExpect(jsonPath("$.data.forceUpdate").value(true))
                    .andExpect(jsonPath("$.data.latestVersion").value("1.10.0"))
                    .andExpect(jsonPath("$.data.minSupportedVersion").value("1.5.0"));

            mockMvc.perform(get("/public/ext/desktop/updates/stable/windows/x86_64/1.6.0/policy"))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.data.updateType").value("OPTIONAL"))
                    .andExpect(jsonPath("$.data.forceUpdate").value(false));

            mockMvc.perform(get("/public/ext/desktop/updates/stable/windows/x86_64/1.10.0/policy"))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.data.updateType").value("UP_TO_DATE"))
                    .andExpect(jsonPath("$.data.forceUpdate").value(false));

            // 8. 下线 1.2.0 后允许删除
            mockMvc.perform(put("/admin/ext/desktop/releases/" + id120 + "/status")
                            .header("satoken-admin", superToken)
                            .contentType(MediaType.APPLICATION_JSON)
                            .content("{\"status\":1}"))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.code").value(200));
            mockMvc.perform(delete("/admin/ext/desktop/releases/" + id120).header("satoken-admin", superToken))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.code").value(200));
        }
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
                        "--ateng.solid.ext.desktop.enabled=" + enabled
                );
    }
}
