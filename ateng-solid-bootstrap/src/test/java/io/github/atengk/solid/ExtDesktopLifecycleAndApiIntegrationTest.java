package io.github.atengk.solid;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.github.atengk.boot.core.context.TenantContextHolder;
import io.github.atengk.boot.core.context.UserContextHolder;
import io.github.atengk.boot.core.spi.TenantIgnoreTableProvider;
import io.github.atengk.boot.flyway.spi.FlywayModuleRegistration;
import io.github.atengk.boot.mybatisplus.context.DataPermissionContextHolder;
import io.github.atengk.solid.common.constant.SolidConstants;
import io.github.atengk.solid.common.event.DomainEventPublisher;
import io.github.atengk.solid.common.event.UserDeletedEvent;
import io.github.atengk.solid.common.spi.auth.AuthPostLogoutHook;
import io.github.atengk.solid.common.spi.extension.SolidExtensionDescriptor;
import io.github.atengk.solid.ext.desktop.enums.DesktopProofAction;
import io.github.atengk.solid.ext.desktop.support.DesktopDeviceProofSupport;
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
import org.springframework.boot.context.properties.bind.Bindable;
import org.springframework.boot.context.properties.bind.Binder;
import org.springframework.context.ConfigurableApplicationContext;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;

import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.Base64;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.CopyOnWriteArrayList;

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
            assertThat(ctx.containsBean("desktopDeviceAdminController")).isFalse();
            assertThat(ctx.containsBean("desktopDevicePublicController")).isFalse();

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
                    .andExpect(jsonPath("$.data.enabledExtensions").value(org.hamcrest.Matchers.hasItem("desktop")))
                    .andExpect(jsonPath("$.data.permissions").value(org.hamcrest.Matchers.not(
                            org.hamcrest.Matchers.hasItem("ext:desktop:release:list")
                    )));

            // 普通业务租户受 platform_only=1 权限过滤与平台守卫双重保护，直访版本发布接口被拒绝（403）
            mockMvc.perform(get("/admin/ext/desktop/releases/page").header("satoken-admin", tenantToken))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.code").value(403));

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

    @ParameterizedTest(name = "终端信任与远程擦除双库闭环：{0}")
    @ValueSource(strings = {"MySQL", "PostgreSQL"})
    @DisplayName("应闭环验证心跳首签密文、非信任强退末会话护栏、恢复信任轮换、匿名防伪离职穿透擦除与 UserDeletedEvent 联动")
    void shouldExecuteDeviceTrustHeartbeatRemoteWipeAndUserDeletedLifecycle(String mode) throws Exception {
        String dbUrl = "jdbc:h2:mem:ext_desktop_dev_" + mode.toLowerCase() + "_" + System.nanoTime()
                + ";MODE=" + mode + ";DATABASE_TO_LOWER=TRUE;DB_CLOSE_DELAY=-1";
        try (ConfigurableApplicationContext ctx = startContext(dbUrl, true, true)) {
            // 1. 验证操作日志敏感参数脱敏清单已纳管 deviceSecret 与 signature
            List<String> excludeParams = Binder.get(ctx.getEnvironment())
                    .bind("ateng.boot.web.operate-log.default-exclude-params", Bindable.listOf(String.class))
                    .orElse(List.of());
            assertThat(excludeParams).contains("deviceSecret", "signature");

            RecordingPostLogoutHook logoutHook = ctx.getBean(RecordingPostLogoutHook.class);
            logoutHook.clear();
            JdbcTemplate jdbc = ctx.getBean(JdbcTemplate.class);
            MockMvc mockMvc = Spec4TestFixtures.buildMockMvc(ctx);
            ObjectMapper mapper = ctx.getBean(ObjectMapper.class);

            // 2. 种子普通业务租户管理员与目标员工，并在平台发布 2.0.0（minSupported=1.5.0）供心跳策略回包验真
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
                            9851L, "终端治理租户套餐", 9860L, "T9860", "终端安全演示租户",
                            9870L, "租户终端管理员", "tenant_dt_admin", 9880L,
                            "dt_tenant_admin", "租户管理", "Ateng@9860",
                            List.of(68000L, 68200L, 68201L, 68202L, 68203L, 68204L)
                    )
            );

            String superToken = Spec4TestFixtures.loginAsSuperAdmin(mockMvc, mapper);
            mockMvc.perform(post("/admin/ext/desktop/releases")
                            .header("satoken-admin", superToken)
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(mapper.writeValueAsString(Map.of(
                                    "channel", "stable",
                                    "target", "windows",
                                    "arch", "x86_64",
                                    "version", "2.0.0",
                                    "minSupportedVersion", "1.5.0",
                                    "downloadUrl", "https://releases.example.com/desktop-2.0.0.exe",
                                    "signature", VALID_ED25519_SIGNATURE,
                                    "status", 0
                            ))))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.code").value(200));

            String webToken = Spec4TestFixtures.loginAndGetToken(
                    mockMvc, mapper, "T9860", "dt_tenant_admin", "Ateng@9860"
            );
            String deskAToken = loginDesktopAndGetToken(
                    mockMvc, mapper, "T9860", "dt_tenant_admin", "Ateng@9860", "desk-win-alpha-01"
            );
            String deskBToken = loginDesktopAndGetToken(
                    mockMvc, mapper, "T9860", "dt_tenant_admin", "Ateng@9860", "desk-win-beta-02"
            );

            // 3. 心跳请求头拒止（非 DESKTOP 与缺失/非法 X-Device-Id -> 129007）
            String hbBody = mapper.writeValueAsString(Map.of(
                    "deviceName", "研发主力机-A",
                    "osType", "WINDOWS",
                    "osVersion", "Windows 11 24H2",
                    "arch", "x86_64",
                    "appVersion", "1.2.0",
                    "channel", "stable"
            ));
            mockMvc.perform(post("/admin/ext/desktop/devices/heartbeat")
                            .header("satoken-admin", deskAToken)
                            .header(SolidConstants.CLIENT_DEVICE_HEADER_NAME, "WEB")
                            .header(SolidConstants.DEVICE_ID_HEADER_NAME, "desk-win-alpha-01")
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(hbBody))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.code").value(129007));

            mockMvc.perform(post("/admin/ext/desktop/devices/heartbeat")
                            .header("satoken-admin", deskAToken)
                            .header(SolidConstants.CLIENT_DEVICE_HEADER_NAME, "DESKTOP")
                            .header(SolidConstants.DEVICE_ID_HEADER_NAME, "bad")
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(hbBody))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.code").value(129007));

            // 4. 首次建档一次性下发明文 deviceSecret（库内密文落盘），二次心跳 deviceSecret 为 null 且回传 FORCE 策略
            MvcResult firstHb = mockMvc.perform(post("/admin/ext/desktop/devices/heartbeat")
                            .header("satoken-admin", deskAToken)
                            .header(SolidConstants.CLIENT_DEVICE_HEADER_NAME, "DESKTOP")
                            .header(SolidConstants.DEVICE_ID_HEADER_NAME, "desk-win-alpha-01")
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(hbBody))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.code").value(200))
                    .andExpect(jsonPath("$.data.trustStatus").value("ACTIVE"))
                    .andExpect(jsonPath("$.data.deviceSecret").isString())
                    .andExpect(jsonPath("$.data.updateType").value("FORCE"))
                    .andExpect(jsonPath("$.data.forceUpdate").value(true))
                    .andExpect(jsonPath("$.data.latestVersion").value("2.0.0"))
                    .andReturn();
            JsonNode firstHbData = mapper.readTree(firstHb.getResponse().getContentAsString(StandardCharsets.UTF_8))
                    .path("data");
            long deskARecordId = firstHbData.path("deviceRecordId").asLong();
            String deskAFirstSecret = firstHbData.path("deviceSecret").asText();
            assertThat(deskARecordId).isPositive();
            assertThat(deskAFirstSecret).isNotBlank();

            String storedCipher = jdbc.queryForObject(
                    "SELECT device_secret_enc FROM ext_desktop_device WHERE id = ?",
                    String.class,
                    deskARecordId
            );
            assertThat(storedCipher).isNotBlank().isNotEqualTo(deskAFirstSecret);

            mockMvc.perform(post("/admin/ext/desktop/devices/heartbeat")
                            .header("satoken-admin", deskAToken)
                            .header(SolidConstants.CLIENT_DEVICE_HEADER_NAME, "DESKTOP")
                            .header(SolidConstants.DEVICE_ID_HEADER_NAME, "desk-win-alpha-01")
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(hbBody))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.data.deviceRecordId").value(deskARecordId))
                    .andExpect(jsonPath("$.data.deviceSecret").isEmpty());

            // 登记第二台终端 desk-b
            MvcResult deskBHb = mockMvc.perform(post("/admin/ext/desktop/devices/heartbeat")
                            .header("satoken-admin", deskBToken)
                            .header(SolidConstants.CLIENT_DEVICE_HEADER_NAME, "DESKTOP")
                            .header(SolidConstants.DEVICE_ID_HEADER_NAME, "desk-win-beta-02")
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(mapper.writeValueAsString(Map.of(
                                    "deviceName", "出差笔记本-B",
                                    "osType", "WINDOWS",
                                    "arch", "x86_64",
                                    "appVersion", "2.0.0",
                                    "channel", "stable"
                            ))))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.data.updateType").value("UP_TO_DATE"))
                    .andReturn();
            JsonNode deskBData = mapper.readTree(deskBHb.getResponse().getContentAsString(StandardCharsets.UTF_8))
                    .path("data");
            long deskBRecordId = deskBData.path("deviceRecordId").asLong();
            String deskBSecret = deskBData.path("deviceSecret").asText();

            // 5. 管理端分页/详情绝不暴露密钥，吊销 desk-a 时因仍有 WEB/desk-b 活跃会话不触发 AuthPostLogoutHook
            MvcResult pageRes = mockMvc.perform(get("/admin/ext/desktop/devices/page")
                            .header("satoken-admin", webToken)
                            .param("trustStatus", "ACTIVE"))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.code").value(200))
                    .andExpect(jsonPath("$.data.total").value(2))
                    .andReturn();
            assertThat(pageRes.getResponse().getContentAsString(StandardCharsets.UTF_8))
                    .doesNotContain(deskAFirstSecret)
                    .doesNotContain(deskBSecret);

            logoutHook.clear();
            mockMvc.perform(post("/admin/ext/desktop/devices/" + deskARecordId + "/revoke")
                            .header("satoken-admin", webToken)
                            .contentType(MediaType.APPLICATION_JSON)
                            .content("{\"reason\":\"例行安全核查吊销\"}"))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.data.trustStatus").value("REVOKED"));
            assertThat(logoutHook.events()).isEmpty();

            // 被强退的 desk-a 旧令牌失效（401），重新登录后心跳被立即拦截返回 129009
            mockMvc.perform(get("/admin/auth/info").header("satoken-admin", deskAToken))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.code").value(401));

            String deskAReloginToken = loginDesktopAndGetToken(
                    mockMvc, mapper, "T9860", "dt_tenant_admin", "Ateng@9860", "desk-win-alpha-01"
            );
            mockMvc.perform(post("/admin/ext/desktop/devices/heartbeat")
                            .header("satoken-admin", deskAReloginToken)
                            .header(SolidConstants.CLIENT_DEVICE_HEADER_NAME, "DESKTOP")
                            .header(SolidConstants.DEVICE_ID_HEADER_NAME, "desk-win-alpha-01")
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(hbBody))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.code").value(129009));

            // 6. 管理员恢复信任（REVOKED -> ACTIVE）清空旧密钥，旧密钥立即无法通过 wipe-check（129012），下次心跳换领新密钥
            mockMvc.perform(put("/admin/ext/desktop/devices/" + deskARecordId + "/trust")
                            .header("satoken-admin", webToken))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.data.trustStatus").value("ACTIVE"));

            String clearedSecret = jdbc.queryForObject(
                    "SELECT device_secret_enc FROM ext_desktop_device WHERE id = ?",
                    String.class,
                    deskARecordId
            );
            assertThat(clearedSecret).isNull();

            mockMvc.perform(post("/public/ext/desktop/devices/wipe-check")
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(buildProofBody(
                                    mapper, deskAFirstSecret, DesktopProofAction.WIPE_CHECK,
                                    deskARecordId, "desk-win-alpha-01", Instant.now().getEpochSecond(),
                                    "nonce-old-secret-0001"
                            )))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.code").value(129012));

            String deskATrustedToken = loginDesktopAndGetToken(
                    mockMvc, mapper, "T9860", "dt_tenant_admin", "Ateng@9860", "desk-win-alpha-01"
            );
            MvcResult rotatedHb = mockMvc.perform(post("/admin/ext/desktop/devices/heartbeat")
                            .header("satoken-admin", deskATrustedToken)
                            .header(SolidConstants.CLIENT_DEVICE_HEADER_NAME, "DESKTOP")
                            .header(SolidConstants.DEVICE_ID_HEADER_NAME, "desk-win-alpha-01")
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(hbBody))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.data.deviceSecret").isString())
                    .andReturn();
            String deskARotatedSecret = mapper.readTree(rotatedHb.getResponse().getContentAsString(StandardCharsets.UTF_8))
                    .path("data").path("deviceSecret").asText();
            assertThat(deskARotatedSecret).isNotBlank().isNotEqualTo(deskAFirstSecret);

            // 7. 员工自助 /devices/my 查看本人设备并阻断自擦当前设备（129008），自助远程擦除另一台设备 desk-b
            mockMvc.perform(get("/admin/ext/desktop/devices/my")
                            .header("satoken-admin", deskATrustedToken)
                            .header(SolidConstants.DEVICE_ID_HEADER_NAME, "desk-win-alpha-01"))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.data.length()").value(2));

            mockMvc.perform(post("/admin/ext/desktop/devices/my/" + deskARecordId + "/wipe")
                            .header("satoken-admin", deskATrustedToken)
                            .header(SolidConstants.DEVICE_ID_HEADER_NAME, "desk-win-alpha-01")
                            .contentType(MediaType.APPLICATION_JSON)
                            .content("{\"reason\":\"误点本机\"}"))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.code").value(129008));

            mockMvc.perform(post("/admin/ext/desktop/devices/my/" + deskBRecordId + "/wipe")
                            .header("satoken-admin", deskATrustedToken)
                            .header(SolidConstants.DEVICE_ID_HEADER_NAME, "desk-win-alpha-01")
                            .contentType(MediaType.APPLICATION_JSON)
                            .content("{\"reason\":\"出差笔记本遗失\"}"))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.data.trustStatus").value("WIPE_PENDING"));

            // 8. 匿名防伪：跨端点签名复用、重放 nonce、过期时间戳统一返回 129012
            long proofTs = Instant.now().getEpochSecond();
            String checkNonce = "nonce-wipe-check-0001";
            String validCheckBody = buildProofBody(
                    mapper, deskBSecret, DesktopProofAction.WIPE_CHECK,
                    deskBRecordId, "desk-win-beta-02", proofTs, checkNonce
            );
            // 跨端点复用 WIPE_CHECK 签名调用 wipe-ack -> 129012（不消耗合法 nonce）
            mockMvc.perform(post("/public/ext/desktop/devices/wipe-ack")
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(validCheckBody))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.code").value(129012));

            // 9. 模拟离职与租户停用双极端场景：匿名 wipe-check 仍穿透返回 129010，重复 nonce 返回 129012，wipe-ack 推进至 WIPED 并幂等
            jdbc.update("UPDATE sys_user SET deleted = id WHERE id = ?", 9880L);
            jdbc.update("UPDATE sys_tenant SET status = 1 WHERE id = ?", 9860L);

            mockMvc.perform(post("/public/ext/desktop/devices/wipe-check")
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(validCheckBody))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.code").value(129010));

            // 相同 nonce 重放立即拒绝 129012
            mockMvc.perform(post("/public/ext/desktop/devices/wipe-check")
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(validCheckBody))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.code").value(129012));

            mockMvc.perform(post("/public/ext/desktop/devices/wipe-ack")
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(buildProofBody(
                                    mapper, deskBSecret, DesktopProofAction.WIPE_ACK,
                                    deskBRecordId, "desk-win-beta-02", proofTs, "nonce-wipe-ack-0001"
                            )))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.code").value(200))
                    .andExpect(jsonPath("$.data.trustStatus").value("WIPED"))
                    .andExpect(jsonPath("$.data.wipedAt").isNotEmpty());

            // 重复 wipe-ack（携新 nonce）幂等返回 WIPED
            mockMvc.perform(post("/public/ext/desktop/devices/wipe-ack")
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(buildProofBody(
                                    mapper, deskBSecret, DesktopProofAction.WIPE_ACK,
                                    deskBRecordId, "desk-win-beta-02", proofTs, "nonce-wipe-ack-0002"
                            )))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.code").value(200))
                    .andExpect(jsonPath("$.data.trustStatus").value("WIPED"));

            // 10. 恢复租户与用户后验证末会话护栏（仅剩 1 个桌面会话时强退准确触发 AuthPostLogoutHook）与 UserDeletedEvent 自动转 WIPE_PENDING
            jdbc.update("UPDATE sys_user SET deleted = 0 WHERE id = ?", 9880L);
            jdbc.update("UPDATE sys_tenant SET status = 0 WHERE id = ?", 9860L);

            // 注销 webToken，使 dt_tenant_admin 仅剩 desk-a 唯一会话，然后由超管跨租户观察态强退触发末会话护栏
            mockMvc.perform(post("/admin/auth/logout").header("satoken-admin", webToken))
                    .andExpect(status().isOk());
            logoutHook.clear();

            mockMvc.perform(post("/admin/ext/desktop/devices/" + deskARecordId + "/revoke")
                            .header("satoken-admin", superToken)
                            .header("X-Tenant-Id", "9860")
                            .contentType(MediaType.APPLICATION_JSON)
                            .content("{\"reason\":\"单会话强退触发末会话护栏\"}"))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.data.trustStatus").value("REVOKED"));
            assertThat(logoutHook.events()).contains("9860:9880:ADMIN_KICKOUT");

            // 发布 UserDeletedEvent：将仍处于 REVOKED 的 desk-a 自动推入 WIPE_PENDING（已 WIPED 的 desk-b 保持 WIPED）
            ctx.getBean(DomainEventPublisher.class).publish(
                    UserDeletedEvent.builder()
                            .tenantId(9860L)
                            .userIds(List.of(9880L))
                            .build()
            );
            String deskAStatusAfterDelete = jdbc.queryForObject(
                    "SELECT trust_status FROM ext_desktop_device WHERE id = ?",
                    String.class,
                    deskARecordId
            );
            String deskBStatusAfterDelete = jdbc.queryForObject(
                    "SELECT trust_status FROM ext_desktop_device WHERE id = ?",
                    String.class,
                    deskBRecordId
            );
            assertThat(deskAStatusAfterDelete).isEqualTo("WIPE_PENDING");
            assertThat(deskBStatusAfterDelete).isEqualTo("WIPED");
        }
    }

    private static String loginDesktopAndGetToken(
            MockMvc mockMvc,
            ObjectMapper mapper,
            String tenantCode,
            String username,
            String password,
            String deviceId
    ) throws Exception {
        MvcResult res = mockMvc.perform(post("/admin/auth/login")
                        .header(SolidConstants.CLIENT_DEVICE_HEADER_NAME, SolidConstants.CLIENT_DEVICE_DESKTOP)
                        .header(SolidConstants.DEVICE_ID_HEADER_NAME, deviceId)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(mapper.writeValueAsString(Map.of(
                                "tenantCode", tenantCode,
                                "username", username,
                                "password", password
                        ))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(200))
                .andReturn();
        return mapper.readTree(res.getResponse().getContentAsString(StandardCharsets.UTF_8))
                .path("data").path("tokenValue").asText();
    }

    private static String buildProofBody(
            ObjectMapper mapper,
            String secret,
            DesktopProofAction action,
            long deviceRecordId,
            String deviceId,
            long timestamp,
            String nonce
    ) throws Exception {
        String signature = DesktopDeviceProofSupport.computeSignature(
                secret, action, deviceRecordId, deviceId, timestamp, nonce
        );
        return mapper.writeValueAsString(Map.of(
                "deviceRecordId", deviceRecordId,
                "deviceId", deviceId,
                "timestamp", timestamp,
                "nonce", nonce,
                "signature", signature
        ));
    }

    private static ConfigurableApplicationContext startContext(String dbUrl, boolean enabled, boolean multiTenant) {
        return new SpringApplicationBuilder(SolidApplication.class, RecordingPostLogoutHookConfig.class)
                .run(
                        "--spring.profiles.active=test",
                        "--server.port=0",
                        "--spring.main.banner-mode=off",
                        "--spring.flyway.enabled=true",
                        "--spring.datasource.url=" + dbUrl,
                        "--ateng.boot.mybatis-plus.crypto.secret-key=AtengSolidTestAesSecretKey202632",
                        "--ateng.solid.init.enabled=true",
                        "--ateng.solid.init.super-admin-password=Ateng@Test2026",
                        "--ateng.solid.auth.captcha-enabled=false",
                        "--ateng.solid.tenant.enabled=" + multiTenant,
                        "--ateng.boot.mybatis-plus.tenant.enabled=" + multiTenant,
                        "--ateng.solid.ext.desktop.enabled=" + enabled
                );
    }

    @Configuration(proxyBeanMethods = false)
    static class RecordingPostLogoutHookConfig {

        @Bean
        RecordingPostLogoutHook recordingPostLogoutHook() {
            return new RecordingPostLogoutHook();
        }
    }

    static final class RecordingPostLogoutHook implements AuthPostLogoutHook {

        private final List<String> events = new CopyOnWriteArrayList<>();

        @Override
        public void afterLogout(Long ownerTenantId, Long userId, String reason) {
            events.add(ownerTenantId + ":" + userId + ":" + reason);
        }

        List<String> events() {
            return events;
        }

        void clear() {
            events.clear();
        }
    }
}
