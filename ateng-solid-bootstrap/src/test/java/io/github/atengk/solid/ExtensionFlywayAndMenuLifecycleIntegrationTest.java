package io.github.atengk.solid;

import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import com.baomidou.mybatisplus.extension.plugins.MybatisPlusInterceptor;
import com.baomidou.mybatisplus.extension.plugins.handler.TenantLineHandler;
import com.baomidou.mybatisplus.extension.plugins.inner.InnerInterceptor;
import com.baomidou.mybatisplus.extension.plugins.inner.TenantLineInnerInterceptor;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.github.atengk.boot.core.context.TenantContextHolder;
import io.github.atengk.boot.core.context.UserContextHolder;
import io.github.atengk.boot.core.spi.TenantIgnoreTableProvider;
import io.github.atengk.boot.flyway.routing.FlywayHistoryTableRegistry;
import io.github.atengk.boot.flyway.spi.FlywayModuleRegistration;
import io.github.atengk.boot.mybatisplus.context.DataPermissionContextHolder;
import io.github.atengk.solid.common.spi.extension.ExtensionFlywayConventions;
import io.github.atengk.solid.common.spi.extension.SolidExtensionDescriptor;
import io.github.atengk.solid.system.entity.SysRoleMenu;
import io.github.atengk.solid.system.entity.SysTenantPackageMenu;
import io.github.atengk.solid.system.mapper.SysRoleMenuMapper;
import io.github.atengk.solid.system.mapper.SysTenantPackageMenuMapper;
import org.flywaydb.core.Flyway;
import org.flywaydb.core.api.MigrationInfo;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.slf4j.MDC;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.boot.builder.SpringApplicationBuilder;
import org.springframework.boot.test.autoconfigure.web.servlet.SpringBootMockMvcBuilderCustomizer;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.ConfigurableApplicationContext;
import org.springframework.context.annotation.Bean;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.setup.DefaultMockMvcBuilder;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.context.WebApplicationContext;

import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static io.github.atengk.solid.TenantAndPackageTestFixtures.createPackageViaHttp;
import static io.github.atengk.solid.TenantAndPackageTestFixtures.createTenantViaHttp;
import static io.github.atengk.solid.TenantAndPackageTestFixtures.loginAndGetToken;
import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * 可插拔扩展 B35 同库独立 Flyway 迁移、多租户忽略自动登记、四大菜单树三前缀隐藏与
 * 停用扩展授权自动保留/复启无损恢复端到端离线集成测试。
 *
 * @author Ateng
 * @since 2026-12-03
 */
class ExtensionFlywayAndMenuLifecycleIntegrationTest {

    private static final String ALPHA_EXT_ID = "demo-alpha";
    private static final String BETA_EXT_ID = "demo-beta";

    private static final Long ALPHA_DIR_ID = 50000L;
    private static final Long ALPHA_PAGE_ID = 50010L;
    private static final Long ALPHA_LIST_BTN_ID = 50011L;
    private static final List<Long> ALPHA_ALL_MENU_IDS = List.of(ALPHA_DIR_ID, ALPHA_PAGE_ID, ALPHA_LIST_BTN_ID);

    private static final Long BETA_DIR_ID = 51000L;
    private static final Long BETA_ORDER_PAGE_ID = 51010L;
    private static final Long BETA_ORDER_LIST_BTN_ID = 51011L;
    private static final Long BETA_ORDER_EXPORT_BTN_ID = 51012L;
    private static final Long BETA_HUB_OUTER_DIR_ID = 51020L;
    private static final Long BETA_HUB_INNER_DIR_ID = 51021L;
    private static final Long BETA_HUB_PAGE_ID = 51022L;
    private static final Long BETA_HUB_QUERY_BTN_ID = 51023L;
    private static final Long BETA_CORE_ADDON_BTN_ID = 51030L;
    private static final Long BETA_CONFIG_PAGE_ID = 51040L;
    private static final List<Long> BETA_ALL_MENU_IDS = List.of(
            BETA_DIR_ID,
            BETA_ORDER_PAGE_ID,
            BETA_ORDER_LIST_BTN_ID,
            BETA_ORDER_EXPORT_BTN_ID,
            BETA_HUB_OUTER_DIR_ID,
            BETA_HUB_INNER_DIR_ID,
            BETA_HUB_PAGE_ID,
            BETA_HUB_QUERY_BTN_ID,
            BETA_CORE_ADDON_BTN_ID,
            BETA_CONFIG_PAGE_ID
    );

    private static final List<String> BETA_ALL_PERMS = List.of(
            "ext:demo-beta:order:list",
            "ext:demo-beta:order:export",
            "ext:demo-beta:hub:query",
            "ext:demo-beta:user-addon:sync"
    );

    private static final List<Long> CORE_MENU_IDS = List.of(
            1000L, 1100L, 1101L, 1102L, 1200L, 1201L, 1202L, 1203L, 1400L, 1401L
    );

    @AfterEach
    void clearContexts() {
        TenantContextHolder.clear();
        UserContextHolder.clear();
        DataPermissionContextHolder.clear();
        MDC.clear();
    }

    @Test
    @DisplayName("B35 PostgreSQL 兼容模式应当无冲突执行多扩展独立历史表迁移并自动跳过多租户忽略表改写")
    void shouldMigrateIndependentExtensionHistoriesAndIgnoreTenantRewriteInPostgresMode() {
        String pgUrl = "jdbc:h2:mem:ext_b35_pg_" + System.nanoTime()
                + ";MODE=PostgreSQL;DATABASE_TO_LOWER=TRUE;DB_CLOSE_DELAY=-1";

        try (ConfigurableApplicationContext ctx = startPhaseContext(pgUrl, true, true)) {
            Flyway coreFlyway = ctx.getBean(Flyway.class);
            JdbcTemplate jdbcTemplate = ctx.getBean(JdbcTemplate.class);
            FlywayHistoryTableRegistry historyRegistry = ctx.getBean(FlywayHistoryTableRegistry.class);
            MybatisPlusInterceptor mpInterceptor = ctx.getBean(MybatisPlusInterceptor.class);
            TenantLineInnerInterceptor tenantInterceptor = findTenantInterceptor(mpInterceptor);
            TenantLineHandler tenantLineHandler = tenantInterceptor.getTenantLineHandler();

            // 1. 内核历史表与双扩展独立历史表版本严格隔离且业务表/菜单种子完整落库
            MigrationInfo[] coreApplied = coreFlyway.info().applied();
            assertThat(coreApplied)
                    .extracting(info -> info.getVersion().getVersion())
                    .containsExactly("1.0.0", "1.0.1", "1.0.2");

            String alphaHistoryTable = ExtensionFlywayConventions.historyTableName(ALPHA_EXT_ID);
            String betaHistoryTable = ExtensionFlywayConventions.historyTableName(BETA_EXT_ID);
            assertThat(jdbcTemplate.queryForList("SELECT version FROM " + alphaHistoryTable + " WHERE success = TRUE", String.class))
                    .contains("1.0.0");
            assertThat(jdbcTemplate.queryForList("SELECT version FROM " + betaHistoryTable + " WHERE success = TRUE", String.class))
                    .contains("1.0.0");
            assertThat(jdbcTemplate.queryForObject("SELECT COUNT(*) FROM ext_demo_alpha_item", Integer.class)).isZero();
            assertThat(jdbcTemplate.queryForObject("SELECT COUNT(*) FROM ext_demo_beta_record", Integer.class)).isZero();
            assertThat(jdbcTemplate.queryForObject(
                    "SELECT COUNT(*) FROM sys_menu WHERE id BETWEEN 50000 AND 51099 AND deleted = 0", Integer.class
            )).isEqualTo(ALPHA_ALL_MENU_IDS.size() + BETA_ALL_MENU_IDS.size());

            // 2. B35 自动登记历史表忽略清单与扩展自定义 TenantIgnoreTableProvider 均应当生效
            assertThat(historyRegistry.getAllHistoryTables())
                    .contains(alphaHistoryTable, betaHistoryTable);
            assertThat(tenantLineHandler.ignoreTable(alphaHistoryTable)).isTrue();
            assertThat(tenantLineHandler.ignoreTable(betaHistoryTable)).isTrue();
            assertThat(tenantLineHandler.ignoreTable("ext_demo_global_meta")).isTrue();
            assertThat(tenantLineHandler.ignoreTable("ext_demo_alpha_item")).isFalse();

            // 3. 在普通租户上下文下真实验证 TenantLineInnerInterceptor 跳过忽略表 SQL 改写且可执行
            TenantContextHolder.runWithTenant(88888L, () -> {
                String rewrittenHistorySql = tenantInterceptor.parserSingle(
                        "SELECT version FROM " + alphaHistoryTable + " WHERE success = TRUE", null
                );
                assertThat(rewrittenHistorySql).doesNotContainIgnoringCase("tenant_id");
                assertThat(jdbcTemplate.queryForList(rewrittenHistorySql, String.class)).contains("1.0.0");

                String rewrittenGlobalSql = tenantInterceptor.parserSingle(
                        "SELECT meta_value FROM ext_demo_global_meta WHERE id = 1", null
                );
                assertThat(rewrittenGlobalSql).doesNotContainIgnoringCase("tenant_id");
                assertThat(jdbcTemplate.queryForObject(rewrittenGlobalSql, String.class)).isEqualTo("1.0.0");

                String rewrittenTenantSql = tenantInterceptor.parserSingle(
                        "SELECT title FROM ext_demo_alpha_item WHERE deleted = 0", null
                );
                assertThat(rewrittenTenantSql).containsIgnoringCase("tenant_id").contains("88888");
            });
        }
    }

    @Test
    @DisplayName("多租户与观察态：停用扩展一致隐藏三前缀及空M目录并保留历史授权，复启后无损恢复")
    void shouldHideAndPreserveDisabledExtensionAcrossMultiTenantRestartLifecycle() throws Exception {
        String dbUrl = "jdbc:h2:mem:ext_lifecycle_multi_" + System.nanoTime()
                + ";MODE=MySQL;DATABASE_TO_LOWER=TRUE;DB_CLOSE_DELAY=-1";

        long pkgId;
        long tenantId;
        long opsRoleId;
        long rootDeptId;
        long semiTenantId;
        long semiBetaRoleId;

        // =========================================================================
        // Phase 1：双扩展同时启用，验证 B35 建表并在套餐/租户/下级角色与用户中完成全量授权
        // =========================================================================
        try (ConfigurableApplicationContext ctx = startPhaseContext(dbUrl, true, true)) {
            MockMvc mockMvc = createMockMvc(ctx);
            ObjectMapper objectMapper = ctx.getBean(ObjectMapper.class);
            TenantLineHandler tenantLineHandler = findTenantInterceptor(ctx.getBean(MybatisPlusInterceptor.class))
                    .getTenantLineHandler();

            assertThat(tenantLineHandler.ignoreTable(ExtensionFlywayConventions.historyTableName(ALPHA_EXT_ID))).isTrue();
            assertThat(tenantLineHandler.ignoreTable(ExtensionFlywayConventions.historyTableName(BETA_EXT_ID))).isTrue();
            assertThat(tenantLineHandler.ignoreTable("ext_demo_global_meta")).isTrue();

            String superToken = loginAndGetToken(mockMvc, objectMapper, "000000", "superadmin", "Ateng@Test2026");

            List<Long> initialPkgMenus = new ArrayList<>();
            initialPkgMenus.addAll(CORE_MENU_IDS);
            initialPkgMenus.addAll(ALPHA_ALL_MENU_IDS);
            initialPkgMenus.addAll(BETA_ALL_MENU_IDS);

            pkgId = createPackageViaHttp(mockMvc, objectMapper, superToken, "扩展全功能套餐", true, initialPkgMenus);
            tenantId = createTenantViaHttp(
                    mockMvc, objectMapper, superToken, "T1301", "扩展测试租户", pkgId, "tadmin", "Ateng@34001"
            );

            String tenantAdminToken = loginAndGetToken(mockMvc, objectMapper, "T1301", "tadmin", "Ateng@34001");
            rootDeptId = resolveRootDeptId(mockMvc, objectMapper, tenantAdminToken);

            List<Long> opsRoleInitialMenus = new ArrayList<>();
            opsRoleInitialMenus.addAll(List.of(1000L, 1100L, 1101L, 1200L, 1201L));
            opsRoleInitialMenus.addAll(ALPHA_ALL_MENU_IDS);
            opsRoleInitialMenus.addAll(BETA_ALL_MENU_IDS);

            opsRoleId = createRoleViaHttp(
                    mockMvc, objectMapper, tenantAdminToken, null, "扩展运维角色", "ops_role", 2, opsRoleInitialMenus
            );
            createUserViaHttp(mockMvc, objectMapper, tenantAdminToken, "ops_user", "扩展运维员", rootDeptId, opsRoleId);

            // 创建“持有全部核心与 alpha 权限、但唯独不含 demo-beta”的子管理员账号，验证停用期防延时提权
            List<Long> subMgrMenus = new ArrayList<>();
            subMgrMenus.addAll(List.of(1000L, 1100L, 1101L, 1102L, 1200L, 1201L, 1202L, 1203L));
            subMgrMenus.addAll(ALPHA_ALL_MENU_IDS);
            long subMgrRoleId = createRoleViaHttp(
                    mockMvc, objectMapper, tenantAdminToken, null, "子管理员角色", "sub_mgr_role", 3, subMgrMenus
            );
            createUserViaHttp(mockMvc, objectMapper, tenantAdminToken, "sub_mgr", "普通子管理员", rootDeptId, subMgrRoleId);

            // 创建半选套餐（menuCheckStrictly=false，不含 2000 目录）及仅绑 [2000, 51040] 的半选角色
            long semiPkgId = createPackageViaHttp(
                    mockMvc,
                    objectMapper,
                    superToken,
                    "半选扩展协同套餐",
                    false,
                    List.of(1100L, 1101L, 1102L, 1200L, 1201L, 1202L, 1203L, 2200L, 2201L, BETA_CONFIG_PAGE_ID)
            );
            semiTenantId = createTenantViaHttp(
                    mockMvc, objectMapper, superToken, "T1302", "半选测试租户", semiPkgId, "semiadmin", "Ateng@34001"
            );
            String semiAdminToken = loginAndGetToken(mockMvc, objectMapper, "T1302", "semiadmin", "Ateng@34001");
            semiBetaRoleId = createRoleViaHttp(
                    mockMvc,
                    objectMapper,
                    semiAdminToken,
                    null,
                    "半选扩展角色",
                    "semi_beta_role",
                    2,
                    List.of(1000L, 1100L, 1101L, 2000L, BETA_CONFIG_PAGE_ID),
                    false
            );

            String opsUserToken = loginAndGetToken(mockMvc, objectMapper, "T1301", "ops_user", "Ateng@User2026");

            // 双扩展启用时：四大树、路由、权限均包含 alpha 与 beta
            assertThat(fetchIdList(mockMvc, objectMapper, "/admin/system/menu/tree", superToken, null))
                    .contains(asStringIds(ALPHA_ALL_MENU_IDS))
                    .contains(asStringIds(BETA_ALL_MENU_IDS));
            assertThat(fetchIdList(mockMvc, objectMapper, "/admin/system/role/menu-tree", tenantAdminToken, null))
                    .contains(asStringIds(ALPHA_ALL_MENU_IDS))
                    .contains(asStringIds(BETA_ALL_MENU_IDS));
            assertThat(fetchIdList(mockMvc, objectMapper, "/admin/auth/routes", opsUserToken, null))
                    .contains("50000", "50010", "51000", "51010", "51020", "51021", "51022", "1100");
            assertThat(fetchInfoFieldList(mockMvc, objectMapper, opsUserToken, null, "permissions"))
                    .contains("ext:demo-alpha:item:list")
                    .containsAll(BETA_ALL_PERMS);
            assertThat(fetchInfoFieldList(mockMvc, objectMapper, opsUserToken, null, "enabledExtensions"))
                    .contains(ALPHA_EXT_ID, BETA_EXT_ID);
        } finally {
            clearContexts();
        }

        // =========================================================================
        // Phase 2：同一数据库重启，仅停用 demo-beta（demo-alpha 保持启用）
        // =========================================================================
        try (ConfigurableApplicationContext ctx = startPhaseContext(dbUrl, true, false)) {
            MockMvc mockMvc = createMockMvc(ctx);
            ObjectMapper objectMapper = ctx.getBean(ObjectMapper.class);
            SysTenantPackageMenuMapper packageMenuMapper = ctx.getBean(SysTenantPackageMenuMapper.class);
            SysRoleMenuMapper roleMenuMapper = ctx.getBean(SysRoleMenuMapper.class);

            String superToken = loginAndGetToken(mockMvc, objectMapper, "000000", "superadmin", "Ateng@Test2026");
            String tenantAdminToken = loginAndGetToken(mockMvc, objectMapper, "T1301", "tadmin", "Ateng@34001");
            String opsUserToken = loginAndGetToken(mockMvc, objectMapper, "T1301", "ops_user", "Ateng@User2026");
            String tenantIdHeader = String.valueOf(tenantId);

            // 新建一个本就无子节点的新空核心 M 目录，验证不会因停用扩展误被裁剪隐藏
            long emptyCoreDirId = createEmptyCoreDirectoryViaHttp(mockMvc, objectMapper, superToken);

            // 1. 平台管理树、租户套餐树、观察态与租户端角色授权树一致隐藏 demo-beta 全节点及掏空 M 目录
            assertThat(fetchIdList(mockMvc, objectMapper, "/admin/system/menu/tree", superToken, null))
                    .contains(String.valueOf(emptyCoreDirId), "50000", "50010", "50011", "1100")
                    .doesNotContain(asStringIds(BETA_ALL_MENU_IDS));
            assertThat(fetchIdList(
                    mockMvc, objectMapper, "/admin/system/menu/tree?status=0&platformOnly=false", superToken, null
            ))
                    .contains("50000", "50010", "50011", "1100")
                    .doesNotContain(asStringIds(BETA_ALL_MENU_IDS));
            assertThat(fetchIdList(mockMvc, objectMapper, "/admin/system/role/menu-tree", superToken, tenantIdHeader))
                    .contains("50000", "50010", "50011", "1100")
                    .doesNotContain(asStringIds(BETA_ALL_MENU_IDS));
            assertThat(fetchIdList(mockMvc, objectMapper, "/admin/system/role/menu-tree", tenantAdminToken, null))
                    .contains("50000", "50010", "50011", "1100")
                    .doesNotContain(asStringIds(BETA_ALL_MENU_IDS));

            // 2. 动态路由与权限接口一致隐藏 demo-beta（含核心 1100 保留、super_admin 观察态隔离）
            assertThat(fetchIdList(mockMvc, objectMapper, "/admin/auth/routes", superToken, tenantIdHeader))
                    .contains("50000", "50010", "1100")
                    .doesNotContain("51000", "51010", "51020", "51021", "51022");
            assertThat(fetchIdList(mockMvc, objectMapper, "/admin/auth/routes", opsUserToken, null))
                    .contains("50000", "50010", "1100")
                    .doesNotContain("51000", "51010", "51020", "51021", "51022");
            assertThat(fetchInfoFieldList(mockMvc, objectMapper, opsUserToken, null, "permissions"))
                    .contains("system:user:list", "ext:demo-alpha:item:list")
                    .doesNotContainAnyElementsOf(BETA_ALL_PERMS);
            assertThat(fetchInfoFieldList(mockMvc, objectMapper, opsUserToken, null, "enabledExtensions"))
                    .contains(ALPHA_EXT_ID)
                    .doesNotContain(BETA_EXT_ID);

            // 3. 套餐/角色详情不回显停用扩展与被掏空 M 目录（避免前端幽灵勾选与假缩减）
            assertThat(fetchDetailMenuIds(mockMvc, objectMapper, "/admin/system/tenant-package/" + pkgId, superToken, null))
                    .containsAll(CORE_MENU_IDS)
                    .containsAll(ALPHA_ALL_MENU_IDS)
                    .doesNotContainAnyElementsOf(BETA_ALL_MENU_IDS);
            assertThat(fetchDetailMenuIds(mockMvc, objectMapper, "/admin/system/role/" + opsRoleId, tenantAdminToken, null))
                    .contains(1000L, 1100L, 1101L, 1200L, 1201L)
                    .containsAll(ALPHA_ALL_MENU_IDS)
                    .doesNotContainAnyElementsOf(BETA_ALL_MENU_IDS);

            // 4. shrink-preview 对仅含可见菜单的提交返回空移除清单，不触发虚假跨租户告警
            List<Long> visiblePackageMenusUnchanged = new ArrayList<>();
            visiblePackageMenusUnchanged.addAll(CORE_MENU_IDS);
            visiblePackageMenusUnchanged.addAll(ALPHA_ALL_MENU_IDS);
            mockMvc.perform(post("/admin/system/tenant-package/shrink-preview")
                            .header("satoken-admin", superToken)
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(objectMapper.writeValueAsString(Map.of(
                                    "packageId", pkgId,
                                    "newMenuIds", visiblePackageMenusUnchanged
                            ))))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.code").value(200))
                    .andExpect(jsonPath("$.data.removedMenuIds.length()").value(0))
                    .andExpect(jsonPath("$.data.affectedTenantCount").value(0));

            // 5. 停用期间编辑套餐（改名并主动缩减可见核心菜单 1400/1401 部门管理）：1400/1401 应被缩减，demo-beta 全集自动保留
            List<Long> shrunkVisiblePackageMenus = new ArrayList<>();
            shrunkVisiblePackageMenus.addAll(List.of(1000L, 1100L, 1101L, 1102L, 1200L, 1201L, 1202L, 1203L));
            shrunkVisiblePackageMenus.addAll(ALPHA_ALL_MENU_IDS);

            MvcResult shrunkPreview = mockMvc.perform(post("/admin/system/tenant-package/shrink-preview")
                            .header("satoken-admin", superToken)
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(objectMapper.writeValueAsString(Map.of(
                                    "packageId", pkgId,
                                    "newMenuIds", shrunkVisiblePackageMenus
                            ))))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.code").value(200))
                    .andExpect(jsonPath("$.data.affectedTenantCount").value(1))
                    .andReturn();
            assertThat(extractLongList(
                    objectMapper.readTree(shrunkPreview.getResponse().getContentAsString(StandardCharsets.UTF_8))
                            .path("data").path("removedMenuIds")
            )).containsExactlyInAnyOrder(1400L, 1401L);

            mockMvc.perform(put("/admin/system/tenant-package")
                            .header("satoken-admin", superToken)
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(objectMapper.writeValueAsString(Map.of(
                                    "id", pkgId,
                                    "packageName", "扩展全功能套餐-已改名",
                                    "menuCheckStrictly", true,
                                    "status", 0,
                                    "menuIds", shrunkVisiblePackageMenus
                            ))))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.code").value(200));

            List<Long> pkgDbMenusAfterUpdate = loadPackageDbMenuIds(packageMenuMapper, pkgId);
            assertThat(pkgDbMenusAfterUpdate)
                    .doesNotContain(1400L, 1401L)
                    .containsAll(ALPHA_ALL_MENU_IDS)
                    .containsAll(BETA_ALL_MENU_IDS);
            List<Long> tenantRoleDbMenusAfterPkgShrink = TenantContextHolder.runWithoutTenant(
                    () -> roleMenuMapper.selectList(
                            Wrappers.<SysRoleMenu>lambdaQuery().eq(SysRoleMenu::getTenantId, tenantId)
                    ).stream().map(SysRoleMenu::getMenuId).distinct().toList()
            );
            assertThat(tenantRoleDbMenusAfterPkgShrink)
                    .doesNotContain(1400L, 1401L)
                    .containsAll(BETA_ALL_MENU_IDS);

            // 6. 非 tenant_admin 子管理员在停用期仍不得编辑或分配持有停用扩展的高权角色 ops_role（防延时提权），
            //    而拥有完整套餐权限的 tenant_admin 编辑 ops_role 正常放行且保留 beta 全集
            String subMgrToken = loginAndGetToken(mockMvc, objectMapper, "T1301", "sub_mgr", "Ateng@User2026");
            List<Long> updatedVisibleRoleMenus = new ArrayList<>();
            updatedVisibleRoleMenus.addAll(List.of(1000L, 1100L, 1101L));
            updatedVisibleRoleMenus.addAll(ALPHA_ALL_MENU_IDS);
            mockMvc.perform(put("/admin/system/role")
                            .header("satoken-admin", subMgrToken)
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(objectMapper.writeValueAsString(Map.of(
                                    "id", opsRoleId,
                                    "roleName", "越权篡改",
                                    "roleKey", "ops_role",
                                    "sort", 2,
                                    "status", 0,
                                    "menuCheckStrictly", true,
                                    "menuIds", updatedVisibleRoleMenus
                            ))))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.code").value(403));

            mockMvc.perform(post("/admin/system/user")
                            .header("satoken-admin", subMgrToken)
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(objectMapper.writeValueAsString(Map.of(
                                    "username", "esc_user",
                                    "nickname", "提权账号",
                                    "password", "Ateng@User2026",
                                    "deptId", rootDeptId,
                                    "roleIds", List.of(opsRoleId),
                                    "status", 0
                            ))))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.code").value(403));

            mockMvc.perform(put("/admin/system/role")
                            .header("satoken-admin", tenantAdminToken)
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(objectMapper.writeValueAsString(Map.of(
                                    "id", opsRoleId,
                                    "roleName", "扩展运维角色-已编辑",
                                    "roleKey", "ops_role",
                                    "sort", 2,
                                    "status", 0,
                                    "menuCheckStrictly", true,
                                    "menuIds", updatedVisibleRoleMenus
                            ))))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.code").value(200));

            List<Long> opsRoleDbMenusAfterUpdate = loadRoleDbMenuIds(roleMenuMapper, tenantId, opsRoleId);
            assertThat(opsRoleDbMenusAfterUpdate)
                    .doesNotContain(1200L, 1201L)
                    .containsAll(ALPHA_ALL_MENU_IDS)
                    .containsAll(BETA_ALL_MENU_IDS);

            // 6.1 半选套餐（menuCheckStrictly=false）下仅凭 51040 支撑的共享核心目录 2000：
            //     详情页应随 51040 一并脱敏（不暴露 2000 防误勾选可见兄弟 2200），且无论是否回传 2000 保存均 200 保留 [2000, 51040]
            String semiAdminToken = loginAndGetToken(mockMvc, objectMapper, "T1302", "semiadmin", "Ateng@34001");
            assertThat(fetchDetailMenuIds(
                    mockMvc, objectMapper, "/admin/system/role/" + semiBetaRoleId, semiAdminToken, null
            ))
                    .containsExactlyInAnyOrder(1000L, 1100L, 1101L)
                    .doesNotContain(2000L, BETA_CONFIG_PAGE_ID);

            mockMvc.perform(put("/admin/system/role")
                            .header("satoken-admin", semiAdminToken)
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(objectMapper.writeValueAsString(Map.of(
                                    "id", semiBetaRoleId,
                                    "roleName", "半选扩展角色-改1",
                                    "roleKey", "semi_beta_role",
                                    "sort", 2,
                                    "status", 0,
                                    "menuCheckStrictly", false,
                                    "menuIds", List.of(1000L, 1100L, 1101L, 1200L, 1201L)
                            ))))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.code").value(200));
            assertThat(loadRoleDbMenuIds(roleMenuMapper, semiTenantId, semiBetaRoleId))
                    .containsExactlyInAnyOrder(1000L, 1100L, 1101L, 1200L, 1201L, 2000L, BETA_CONFIG_PAGE_ID);

            mockMvc.perform(put("/admin/system/role")
                            .header("satoken-admin", semiAdminToken)
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(objectMapper.writeValueAsString(Map.of(
                                    "id", semiBetaRoleId,
                                    "roleName", "半选扩展角色-改2",
                                    "roleKey", "semi_beta_role",
                                    "sort", 2,
                                    "status", 0,
                                    "menuCheckStrictly", false,
                                    "menuIds", List.of(1000L, 1100L, 1101L, 2000L)
                            ))))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.code").value(200));
            assertThat(loadRoleDbMenuIds(roleMenuMapper, semiTenantId, semiBetaRoleId))
                    .containsExactlyInAnyOrder(1000L, 1100L, 1101L, 2000L, BETA_CONFIG_PAGE_ID);

            // 7. 停用期间新建套餐/角色或为未持有 beta 的干净角色新增分配 beta 菜单应当返回 102006 阻断
            mockMvc.perform(post("/admin/system/tenant-package")
                            .header("satoken-admin", superToken)
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(objectMapper.writeValueAsString(Map.of(
                                    "packageName", "非法分配停用扩展套餐",
                                    "menuCheckStrictly", true,
                                    "menuIds", List.of(1000L, 1100L, BETA_ORDER_PAGE_ID)
                            ))))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.code").value(102006));

            mockMvc.perform(post("/admin/system/role")
                            .header("satoken-admin", tenantAdminToken)
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(objectMapper.writeValueAsString(Map.of(
                                    "roleName", "非法分配角色",
                                    "roleKey", "illegal_ext_role",
                                    "sort", 9,
                                    "menuIds", List.of(1000L, 1100L, BETA_ORDER_PAGE_ID)
                            ))))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.code").value(102006));

            long cleanRoleId = createRoleViaHttp(
                    mockMvc, objectMapper, tenantAdminToken, null, "纯净角色", "clean_role", 10, List.of(1000L, 1100L, 1101L)
            );
            mockMvc.perform(put("/admin/system/role")
                            .header("satoken-admin", tenantAdminToken)
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(objectMapper.writeValueAsString(Map.of(
                                    "id", cleanRoleId,
                                    "roleName", "纯净角色",
                                    "roleKey", "clean_role",
                                    "sort", 10,
                                    "status", 0,
                                    "menuIds", List.of(1000L, 1100L, 1101L, BETA_ORDER_PAGE_ID)
                            ))))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.code").value(102006));
        } finally {
            clearContexts();
        }

        // =========================================================================
        // Phase 3：同一数据库重启并重新启用 demo-beta，校验历史路由、权限与详情 100% 无损恢复
        // =========================================================================
        try (ConfigurableApplicationContext ctx = startPhaseContext(dbUrl, true, true)) {
            MockMvc mockMvc = createMockMvc(ctx);
            ObjectMapper objectMapper = ctx.getBean(ObjectMapper.class);

            String superToken = loginAndGetToken(mockMvc, objectMapper, "000000", "superadmin", "Ateng@Test2026");
            String tenantAdminToken = loginAndGetToken(mockMvc, objectMapper, "T1301", "tadmin", "Ateng@34001");
            String opsUserToken = loginAndGetToken(mockMvc, objectMapper, "T1301", "ops_user", "Ateng@User2026");

            assertThat(fetchDetailMenuIds(mockMvc, objectMapper, "/admin/system/tenant-package/" + pkgId, superToken, null))
                    .doesNotContain(1400L, 1401L)
                    .containsAll(ALPHA_ALL_MENU_IDS)
                    .containsAll(BETA_ALL_MENU_IDS);
            assertThat(fetchDetailMenuIds(mockMvc, objectMapper, "/admin/system/role/" + opsRoleId, tenantAdminToken, null))
                    .doesNotContain(1200L, 1201L)
                    .containsAll(ALPHA_ALL_MENU_IDS)
                    .containsAll(BETA_ALL_MENU_IDS);

            String semiAdminToken = loginAndGetToken(mockMvc, objectMapper, "T1302", "semiadmin", "Ateng@34001");
            assertThat(fetchDetailMenuIds(
                    mockMvc, objectMapper, "/admin/system/role/" + semiBetaRoleId, semiAdminToken, null
            )).containsExactlyInAnyOrder(1000L, 1100L, 1101L, 2000L, BETA_CONFIG_PAGE_ID);

            assertThat(fetchIdList(mockMvc, objectMapper, "/admin/system/menu/tree", superToken, null))
                    .contains(asStringIds(BETA_ALL_MENU_IDS));
            assertThat(fetchIdList(
                    mockMvc, objectMapper, "/admin/system/menu/tree?status=0&platformOnly=false", superToken, null
            )).contains(asStringIds(BETA_ALL_MENU_IDS));
            assertThat(fetchIdList(mockMvc, objectMapper, "/admin/system/role/menu-tree", tenantAdminToken, null))
                    .contains(asStringIds(BETA_ALL_MENU_IDS));

            assertThat(fetchIdList(mockMvc, objectMapper, "/admin/auth/routes", opsUserToken, null))
                    .contains("50000", "50010", "51000", "51010", "51020", "51021", "51022", "1100");
            assertThat(fetchInfoFieldList(mockMvc, objectMapper, opsUserToken, null, "permissions"))
                    .contains("system:user:list", "ext:demo-alpha:item:list")
                    .containsAll(BETA_ALL_PERMS);
            assertThat(fetchInfoFieldList(mockMvc, objectMapper, opsUserToken, null, "enabledExtensions"))
                    .contains(ALPHA_EXT_ID, BETA_EXT_ID);
        } finally {
            clearContexts();
        }
    }

    @Test
    @DisplayName("单租户模式：停用扩展一致隐藏菜单/路由/权限并在修改角色其他菜单后保留绑定，复启无损恢复")
    void shouldHideAndPreserveDisabledExtensionAcrossSingleTenantRestartLifecycle() throws Exception {
        String dbUrl = "jdbc:h2:mem:ext_lifecycle_single_" + System.nanoTime()
                + ";MODE=MySQL;DATABASE_TO_LOWER=TRUE;DB_CLOSE_DELAY=-1";

        long singleRoleId;

        // Phase 1：单租户模式启用 alpha + beta，创建平台角色与用户
        try (ConfigurableApplicationContext ctx = startPhaseContext(dbUrl, false, true)) {
            MockMvc mockMvc = createMockMvc(ctx);
            ObjectMapper objectMapper = ctx.getBean(ObjectMapper.class);

            String superToken = loginAndGetToken(mockMvc, objectMapper, "000000", "superadmin", "Ateng@Test2026");

            List<Long> singleRoleMenus = new ArrayList<>();
            singleRoleMenus.addAll(List.of(1000L, 1100L, 1101L, 1200L, 1201L));
            singleRoleMenus.addAll(ALPHA_ALL_MENU_IDS);
            singleRoleMenus.addAll(BETA_ALL_MENU_IDS);

            singleRoleId = createRoleViaHttp(
                    mockMvc, objectMapper, superToken, null, "单租户业务员", "single_ops", 2, singleRoleMenus
            );
            createUserViaHttp(mockMvc, objectMapper, superToken, "single_user", "单租户专员", 100L, singleRoleId);

            String singleUserToken = loginAndGetToken(mockMvc, objectMapper, "000000", "single_user", "Ateng@User2026");
            assertThat(fetchIdList(mockMvc, objectMapper, "/admin/auth/routes", singleUserToken, null))
                    .contains("50000", "51000", "51020", "51022");
            assertThat(fetchInfoFieldList(mockMvc, objectMapper, singleUserToken, null, "permissions"))
                    .containsAll(BETA_ALL_PERMS);
        } finally {
            clearContexts();
        }

        // Phase 2：单租户模式停用 beta，校验隐藏与编辑保留
        try (ConfigurableApplicationContext ctx = startPhaseContext(dbUrl, false, false)) {
            MockMvc mockMvc = createMockMvc(ctx);
            ObjectMapper objectMapper = ctx.getBean(ObjectMapper.class);
            SysRoleMenuMapper roleMenuMapper = ctx.getBean(SysRoleMenuMapper.class);

            String superToken = loginAndGetToken(mockMvc, objectMapper, "000000", "superadmin", "Ateng@Test2026");
            String singleUserToken = loginAndGetToken(mockMvc, objectMapper, "000000", "single_user", "Ateng@User2026");

            assertThat(fetchIdList(mockMvc, objectMapper, "/admin/system/menu/tree", superToken, null))
                    .contains("50000", "50010", "50011")
                    .doesNotContain(asStringIds(BETA_ALL_MENU_IDS));
            assertThat(fetchIdList(mockMvc, objectMapper, "/admin/system/role/menu-tree", superToken, null))
                    .contains("50000", "50010", "50011")
                    .doesNotContain(asStringIds(BETA_ALL_MENU_IDS));
            assertThat(fetchIdList(mockMvc, objectMapper, "/admin/auth/routes", singleUserToken, null))
                    .contains("50000", "50010", "1100")
                    .doesNotContain("51000", "51010", "51020", "51021", "51022");
            assertThat(fetchInfoFieldList(mockMvc, objectMapper, singleUserToken, null, "permissions"))
                    .contains("system:user:list", "ext:demo-alpha:item:list")
                    .doesNotContainAnyElementsOf(BETA_ALL_PERMS);

            List<Long> editedVisibleMenus = new ArrayList<>();
            editedVisibleMenus.addAll(List.of(1000L, 1100L, 1101L));
            editedVisibleMenus.addAll(ALPHA_ALL_MENU_IDS);
            mockMvc.perform(put("/admin/system/role")
                            .header("satoken-admin", superToken)
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(objectMapper.writeValueAsString(Map.of(
                                    "id", singleRoleId,
                                    "roleName", "单租户业务员-改",
                                    "roleKey", "single_ops",
                                    "sort", 2,
                                    "status", 0,
                                    "menuCheckStrictly", true,
                                    "menuIds", editedVisibleMenus
                            ))))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.code").value(200));

            assertThat(loadRoleDbMenuIds(roleMenuMapper, 0L, singleRoleId))
                    .doesNotContain(1200L, 1201L)
                    .containsAll(ALPHA_ALL_MENU_IDS)
                    .containsAll(BETA_ALL_MENU_IDS);
        } finally {
            clearContexts();
        }

        // Phase 3：单租户模式复启 beta，验证无损恢复
        try (ConfigurableApplicationContext ctx = startPhaseContext(dbUrl, false, true)) {
            MockMvc mockMvc = createMockMvc(ctx);
            ObjectMapper objectMapper = ctx.getBean(ObjectMapper.class);

            String superToken = loginAndGetToken(mockMvc, objectMapper, "000000", "superadmin", "Ateng@Test2026");
            String singleUserToken = loginAndGetToken(mockMvc, objectMapper, "000000", "single_user", "Ateng@User2026");

            assertThat(fetchDetailMenuIds(mockMvc, objectMapper, "/admin/system/role/" + singleRoleId, superToken, null))
                    .doesNotContain(1200L, 1201L)
                    .containsAll(BETA_ALL_MENU_IDS);
            assertThat(fetchIdList(mockMvc, objectMapper, "/admin/auth/routes", singleUserToken, null))
                    .contains("50000", "51000", "51010", "51020", "51021", "51022");
            assertThat(fetchInfoFieldList(mockMvc, objectMapper, singleUserToken, null, "permissions"))
                    .contains("ext:demo-alpha:item:list")
                    .containsAll(BETA_ALL_PERMS);
        } finally {
            clearContexts();
        }
    }

    private static ConfigurableApplicationContext startPhaseContext(
            String jdbcUrl,
            boolean tenantEnabled,
            boolean demoBetaEnabled
    ) {
        ConfigurableApplicationContext ctx = new SpringApplicationBuilder(
                SolidApplication.class,
                SyntheticExtensionTestConfig.class
        ).run(
                "--spring.profiles.active=test",
                "--server.port=0",
                "--spring.main.banner-mode=off",
                "--spring.flyway.enabled=true",
                "--ateng.solid.init.enabled=true",
                "--ateng.solid.auth.captcha-enabled=false",
                "--ateng.solid.tenant.enabled=" + tenantEnabled,
                "--ateng.boot.mybatis-plus.tenant.enabled=" + tenantEnabled,
                "--spring.datasource.url=" + jdbcUrl,
                "--test.ext.demo-beta.enabled=" + demoBetaEnabled
        );
        assertThat(ctx.getEnvironment().getActiveProfiles()).containsExactly("test");
        assertThat(ctx.getEnvironment().getProperty("spring.datasource.url")).startsWith("jdbc:h2:mem:");
        return ctx;
    }

    private static MockMvc createMockMvc(ConfigurableApplicationContext ctx) {
        WebApplicationContext wac = (WebApplicationContext) ctx;
        DefaultMockMvcBuilder builder = MockMvcBuilders.webAppContextSetup(wac);
        new SpringBootMockMvcBuilderCustomizer(wac).customize(builder);
        return builder.build();
    }

    private static TenantLineInnerInterceptor findTenantInterceptor(MybatisPlusInterceptor interceptor) {
        for (InnerInterceptor inner : interceptor.getInterceptors()) {
            if (inner instanceof TenantLineInnerInterceptor tenantInner) {
                return tenantInner;
            }
        }
        throw new IllegalStateException("未在 MybatisPlusInterceptor 中找到 TenantLineInnerInterceptor");
    }

    private static long createEmptyCoreDirectoryViaHttp(
            MockMvc mockMvc,
            ObjectMapper objectMapper,
            String superToken
    ) throws Exception {
        MvcResult result = mockMvc.perform(post("/admin/system/menu")
                        .header("satoken-admin", superToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.ofEntries(
                                Map.entry("parentId", 0),
                                Map.entry("menuType", "M"),
                                Map.entry("title", "空白核心目录"),
                                Map.entry("path", "/core-empty-dir"),
                                Map.entry("sort", 200),
                                Map.entry("visible", 0),
                                Map.entry("status", 0),
                                Map.entry("platformOnly", false)
                        ))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(200))
                .andReturn();
        return Long.parseLong(
                objectMapper.readTree(result.getResponse().getContentAsString(StandardCharsets.UTF_8))
                        .path("data").asText()
        );
    }

    private static long resolveRootDeptId(
            MockMvc mockMvc,
            ObjectMapper objectMapper,
            String token
    ) throws Exception {
        MvcResult result = mockMvc.perform(get("/admin/system/dept/tree").header("satoken-admin", token))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(200))
                .andReturn();
        JsonNode root = objectMapper.readTree(result.getResponse().getContentAsString(StandardCharsets.UTF_8));
        return Long.parseLong(root.path("data").get(0).path("id").asText());
    }

    private static long createRoleViaHttp(
            MockMvc mockMvc,
            ObjectMapper objectMapper,
            String token,
            String tenantHeader,
            String roleName,
            String roleKey,
            int sort,
            List<Long> menuIds
    ) throws Exception {
        return createRoleViaHttp(mockMvc, objectMapper, token, tenantHeader, roleName, roleKey, sort, menuIds, true);
    }

    private static long createRoleViaHttp(
            MockMvc mockMvc,
            ObjectMapper objectMapper,
            String token,
            String tenantHeader,
            String roleName,
            String roleKey,
            int sort,
            List<Long> menuIds,
            boolean menuCheckStrictly
    ) throws Exception {
        var req = post("/admin/system/role")
                .header("satoken-admin", token)
                .contentType(MediaType.APPLICATION_JSON)
                .content(objectMapper.writeValueAsString(Map.of(
                        "roleName", roleName,
                        "roleKey", roleKey,
                        "sort", sort,
                        "status", 0,
                        "menuCheckStrictly", menuCheckStrictly,
                        "menuIds", menuIds
                )));
        if (tenantHeader != null) {
            req.header("X-Tenant-Id", tenantHeader);
        }
        MvcResult res = mockMvc.perform(req)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(200))
                .andReturn();
        return Long.parseLong(
                objectMapper.readTree(res.getResponse().getContentAsString(StandardCharsets.UTF_8))
                        .path("data").asText()
        );
    }

    private static void createUserViaHttp(
            MockMvc mockMvc,
            ObjectMapper objectMapper,
            String token,
            String username,
            String nickname,
            long deptId,
            long roleId
    ) throws Exception {
        mockMvc.perform(post("/admin/system/user")
                        .header("satoken-admin", token)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of(
                                "username", username,
                                "nickname", nickname,
                                "password", "Ateng@User2026",
                                "deptId", deptId,
                                "roleIds", List.of(roleId),
                                "status", 0
                        ))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(200));
    }

    private static List<String> fetchIdList(
            MockMvc mockMvc,
            ObjectMapper objectMapper,
            String url,
            String token,
            String tenantHeader
    ) throws Exception {
        var req = get(url).header("satoken-admin", token);
        if (tenantHeader != null) {
            req.header("X-Tenant-Id", tenantHeader);
        }
        MvcResult res = mockMvc.perform(req)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(200))
                .andReturn();
        return objectMapper.readTree(res.getResponse().getContentAsString(StandardCharsets.UTF_8))
                .path("data").findValuesAsText("id");
    }

    private static List<String> fetchInfoFieldList(
            MockMvc mockMvc,
            ObjectMapper objectMapper,
            String token,
            String tenantHeader,
            String fieldName
    ) throws Exception {
        var req = get("/admin/auth/info").header("satoken-admin", token);
        if (tenantHeader != null) {
            req.header("X-Tenant-Id", tenantHeader);
        }
        MvcResult res = mockMvc.perform(req)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(200))
                .andReturn();
        JsonNode arr = objectMapper.readTree(res.getResponse().getContentAsString(StandardCharsets.UTF_8))
                .path("data").path(fieldName);
        List<String> values = new ArrayList<>(arr.size());
        for (JsonNode node : arr) {
            values.add(node.asText());
        }
        return values;
    }

    private static List<Long> fetchDetailMenuIds(
            MockMvc mockMvc,
            ObjectMapper objectMapper,
            String url,
            String token,
            String tenantHeader
    ) throws Exception {
        var req = get(url).header("satoken-admin", token);
        if (tenantHeader != null) {
            req.header("X-Tenant-Id", tenantHeader);
        }
        MvcResult res = mockMvc.perform(req)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(200))
                .andReturn();
        JsonNode arr = objectMapper.readTree(res.getResponse().getContentAsString(StandardCharsets.UTF_8))
                .path("data").path("menuIds");
        return extractLongList(arr);
    }

    private static List<Long> extractLongList(JsonNode arrayNode) {
        List<Long> values = new ArrayList<>(arrayNode.size());
        for (JsonNode node : arrayNode) {
            values.add(Long.parseLong(node.asText()));
        }
        return values;
    }

    private static String[] asStringIds(List<Long> ids) {
        return ids.stream().map(String::valueOf).toArray(String[]::new);
    }

    private static List<Long> loadPackageDbMenuIds(SysTenantPackageMenuMapper mapper, long packageId) {
        return TenantContextHolder.runWithoutTenant(() -> mapper.selectList(
                Wrappers.<SysTenantPackageMenu>lambdaQuery()
                        .eq(SysTenantPackageMenu::getPackageId, packageId)
        ).stream().map(SysTenantPackageMenu::getMenuId).toList());
    }

    private static List<Long> loadRoleDbMenuIds(SysRoleMenuMapper mapper, long tenantId, long roleId) {
        return TenantContextHolder.runWithTenant(tenantId, () -> mapper.selectList(
                Wrappers.<SysRoleMenu>lambdaQuery()
                        .eq(SysRoleMenu::getTenantId, tenantId)
                        .eq(SysRoleMenu::getRoleId, roleId)
        ).stream().map(SysRoleMenu::getMenuId).toList());
    }

    /**
     * 仅在本测试显式引用的合成扩展 B35 Flyway 注册、忽略表声明与运行时启停描述符测试配置。
     */
    @TestConfiguration(proxyBeanMethods = false)
    static class SyntheticExtensionTestConfig {

        @Bean
        FlywayModuleRegistration extDemoAlphaFlywayRegistration() {
            return FlywayModuleRegistration.builder(ExtensionFlywayConventions.moduleName(ALPHA_EXT_ID))
                    .locations(ExtensionFlywayConventions.migrationLocation(ALPHA_EXT_ID))
                    .table(ExtensionFlywayConventions.historyTableName(ALPHA_EXT_ID))
                    .baselineOnMigrate(true)
                    .baselineVersion(ExtensionFlywayConventions.DEFAULT_BASELINE_VERSION)
                    .order(ExtensionFlywayConventions.DEFAULT_MODULE_ORDER)
                    .build();
        }

        @Bean
        FlywayModuleRegistration extDemoBetaFlywayRegistration() {
            return FlywayModuleRegistration.builder(ExtensionFlywayConventions.moduleName(BETA_EXT_ID))
                    .locations(ExtensionFlywayConventions.migrationLocation(BETA_EXT_ID))
                    .table(ExtensionFlywayConventions.historyTableName(BETA_EXT_ID))
                    .baselineOnMigrate(true)
                    .baselineVersion(ExtensionFlywayConventions.DEFAULT_BASELINE_VERSION)
                    .order(ExtensionFlywayConventions.DEFAULT_MODULE_ORDER + 1)
                    .build();
        }

        @Bean
        TenantIgnoreTableProvider extGlobalMetaTenantIgnoreTableProvider() {
            return () -> Set.of("ext_demo_global_meta");
        }

        @Bean
        SolidExtensionDescriptor demoAlphaExtensionDescriptor() {
            return () -> ALPHA_EXT_ID;
        }

        @Bean
        @ConditionalOnProperty(name = "test.ext.demo-beta.enabled", havingValue = "true")
        SolidExtensionDescriptor demoBetaExtensionDescriptor() {
            return new SolidExtensionDescriptor() {
                @Override
                public String getExtensionId() {
                    return BETA_EXT_ID;
                }

                @Override
                public boolean isTenantPackageGated() {
                    return true;
                }
            };
        }
    }
}
