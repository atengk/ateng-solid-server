package io.github.atengk.solid;

import io.github.atengk.boot.core.context.TenantContextHolder;
import io.github.atengk.boot.core.context.UserContextHolder;
import io.github.atengk.boot.core.model.PageResult;
import io.github.atengk.boot.core.util.PasswordUtil;
import io.github.atengk.boot.mybatisplus.context.DataPermissionContextHolder;
import io.github.atengk.solid.common.constant.SolidConstants;
import io.github.atengk.solid.common.enums.CommonStatusEnum;
import io.github.atengk.solid.system.api.enums.DataScopeType;
import io.github.atengk.solid.system.entity.SysMenu;
import io.github.atengk.solid.system.entity.SysRole;
import io.github.atengk.solid.system.entity.SysTenantPackage;
import io.github.atengk.solid.system.entity.SysUser;
import io.github.atengk.solid.system.mapper.SysDictDataMapper;
import io.github.atengk.solid.system.mapper.SysDictDataMapper.DictTypeDataCount;
import io.github.atengk.solid.system.mapper.SysMenuMapper;
import io.github.atengk.solid.system.mapper.SysRoleMapper;
import io.github.atengk.solid.system.mapper.SysTenantPackageMapper;
import io.github.atengk.solid.system.mapper.SysUserMapper;
import io.github.atengk.solid.system.request.DeptSaveRequest;
import io.github.atengk.solid.system.request.DictDataSaveRequest;
import io.github.atengk.solid.system.request.DictTypeSaveRequest;
import io.github.atengk.solid.system.request.MenuSaveRequest;
import io.github.atengk.solid.system.request.RoleDataScopeRequest;
import io.github.atengk.solid.system.request.RoleSaveRequest;
import io.github.atengk.solid.system.request.TenantPackageSaveRequest;
import io.github.atengk.solid.system.request.UserCreateRequest;
import io.github.atengk.solid.system.request.UserQueryRequest;
import io.github.atengk.solid.system.service.SysDeptService;
import io.github.atengk.solid.system.service.SysDictService;
import io.github.atengk.solid.system.service.SysMenuService;
import io.github.atengk.solid.system.service.SysRoleQueryService;
import io.github.atengk.solid.system.service.SysRoleService;
import io.github.atengk.solid.system.service.SysTenantPackageQueryService;
import io.github.atengk.solid.system.service.SysTenantPackageService;
import io.github.atengk.solid.system.service.SysUserQueryService;
import io.github.atengk.solid.system.service.SysUserService;
import io.github.atengk.solid.system.support.SystemContextSupport;
import io.github.atengk.solid.system.vo.MenuVO;
import io.github.atengk.solid.system.vo.RoleDetailVO;
import io.github.atengk.solid.system.vo.TenantPackageDetailVO;
import io.github.atengk.solid.system.vo.UserDetailVO;
import io.github.atengk.solid.system.vo.UserOptionVO;
import io.github.atengk.solid.system.vo.UserVO;
import org.flywaydb.core.Flyway;
import org.flywaydb.core.api.Location;
import org.flywaydb.core.api.MigrationInfo;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.slf4j.MDC;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.TestPropertySource;

import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * H2 {@code MODE=PostgreSQL} 离线兼容专项集成测试：校验 PG DDL 迁移、种子、超管引导、
 * 6 个整型开关列 CRUD/VO 往返、跨库 SQL 投影与悲观行锁路径。
 *
 * @author Ateng
 * @since 2026-11-29
 */
@SpringBootTest(classes = SolidApplication.class)
@ActiveProfiles("test")
@TestPropertySource(properties = {
        "spring.datasource.url=jdbc:h2:mem:ateng_solid_pg_test;MODE=PostgreSQL;DATABASE_TO_LOWER=TRUE;DB_CLOSE_DELAY=-1",
        "ateng.solid.init.enabled=true",
        "ateng.solid.tenant.enabled=true",
        "ateng.boot.mybatis-plus.tenant.enabled=true"
})
class PostgresCompatibilityIntegrationTest {

    @Autowired
    private Flyway flyway;
    @Autowired
    private JdbcTemplate jdbcTemplate;
    @Autowired
    private SysDictDataMapper sysDictDataMapper;
    @Autowired
    private SysRoleMapper sysRoleMapper;
    @Autowired
    private SysMenuMapper sysMenuMapper;
    @Autowired
    private SysTenantPackageMapper sysTenantPackageMapper;
    @Autowired
    private SysUserMapper sysUserMapper;
    @Autowired
    private SysRoleService sysRoleService;
    @Autowired
    private SysRoleQueryService sysRoleQueryService;
    @Autowired
    private SysMenuService sysMenuService;
    @Autowired
    private SysTenantPackageService sysTenantPackageService;
    @Autowired
    private SysTenantPackageQueryService sysTenantPackageQueryService;
    @Autowired
    private SysDeptService sysDeptService;
    @Autowired
    private SysDictService sysDictService;
    @Autowired
    private SysUserService sysUserService;
    @Autowired
    private SysUserQueryService sysUserQueryService;

    @AfterEach
    void clearContexts() {
        TenantContextHolder.clear();
        UserContextHolder.clear();
        DataPermissionContextHolder.clear();
        MDC.clear();
    }

    @Test
    @DisplayName("应当在 H2 MODE=PostgreSQL 下正确路由 postgresql+common 迁移并完成超管初始化")
    void shouldMigratePostgresScriptsAndBootstrapSuperAdmin() {
        MigrationInfo[] applied = flyway.info().applied();
        assertThat(applied)
                .extracting(info -> info.getVersion().getVersion())
                .containsExactly("1.0.0", "1.0.1", "1.0.2");
        assertThat(Arrays.stream(flyway.getConfiguration().getLocations()).map(Location::getDescriptor).toList())
                .containsExactlyInAnyOrder("classpath:db/migration/system/postgresql", "classpath:db/migration/system/common");
        assertThat(applied[0].getPhysicalLocation().replace('\\', '/'))
                .endsWith("postgresql/V1.0.0__system_init_schema.sql");
        assertThat(applied[1].getPhysicalLocation().replace('\\', '/'))
                .endsWith("common/V1.0.1__system_init_seed.sql");
        assertThat(applied[2].getPhysicalLocation().replace('\\', '/'))
                .endsWith("common/V1.0.2__add_role_name_unique_index.sql");
        assertThat(flyway.info().pending()).isEmpty();

        Map<String, Object> adminRow = jdbcTemplate.queryForMap(
                "SELECT id, password, status FROM sys_user WHERE tenant_id = 0 AND username = 'superadmin' AND deleted = 0"
        );
        assertThat(((Number) adminRow.get("status")).intValue()).isEqualTo(CommonStatusEnum.NORMAL.getCode());
        assertThat(PasswordUtil.matches("Ateng@Test2026", String.valueOf(adminRow.get("password")))).isTrue();
    }

    @Test
    @DisplayName("应当在 PG 兼容模式下完成 6 个布尔标记列 CRUD/VO 往返、字典计数、LIKE 转义查询、数据权限与悲观锁")
    void shouldSupportFlagsCrudQueriesDataScopeAndPessimisticLockInPostgresMode() {
        Long superAdminId = jdbcTemplate.queryForObject(
                "SELECT id FROM sys_user WHERE tenant_id = 0 AND username = 'superadmin' AND deleted = 0",
                Long.class
        );
        assertThat(superAdminId).isNotNull();

        // 1. 字典分组聚合 SQL 映射（验证 AS dict_type 下划线别名在 PG 小写折叠下正确映射到 dictType）
        List<DictTypeDataCount> counts = sysDictDataMapper.countActiveByDictTypes(
                List.of("sys_user_gender", "sys_yes_no")
        );
        Map<String, Long> countMap = counts.stream()
                .collect(Collectors.toMap(DictTypeDataCount::getDictType, DictTypeDataCount::getTotal));
        assertThat(countMap).containsEntry("sys_user_gender", 3L).containsEntry("sys_yes_no", 2L);

        Long pkgId = null;
        Long dirMenuId = null;
        Long pageMenuId = null;
        Long roleId = null;
        Long userId = null;
        Long deptId = null;
        Long dictTypeId = null;
        Long dictDataId = null;

        try {
            bindPlatformSuperAdmin(superAdminId);

            // 2. SysTenantPackage.menuCheckStrictly (Integer 0/1 <-> Boolean)
            TenantPackageSaveRequest pkgReq = new TenantPackageSaveRequest();
            pkgReq.setPackageName("PG兼容测试套餐");
            pkgReq.setMenuCheckStrictly(false);
            pkgReq.setStatus(CommonStatusEnum.NORMAL.getCode());
            pkgReq.setMenuIds(List.of(1000L, 1100L, 1101L));
            pkgId = sysTenantPackageService.createPackage(pkgReq);

            final Long createdPkgId = pkgId;
            SysTenantPackage pkgEntity = TenantContextHolder.runWithoutTenant(
                    () -> sysTenantPackageMapper.selectById(createdPkgId)
            );
            assertThat(pkgEntity.getMenuCheckStrictly()).isEqualTo(SystemContextSupport.FLAG_FALSE);
            TenantPackageDetailVO pkgDetail = sysTenantPackageQueryService.getDetail(pkgId);
            assertThat(pkgDetail.getMenuCheckStrictly()).isFalse();

            pkgReq.setId(pkgId);
            pkgReq.setMenuCheckStrictly(true);
            sysTenantPackageService.updatePackage(pkgReq);
            assertThat(sysTenantPackageQueryService.getDetail(pkgId).getMenuCheckStrictly()).isTrue();

            // 3. SysMenu.{keepAlive, isExternal, platformOnly} (Integer 0/1 <-> Boolean)
            MenuSaveRequest dirReq = OrgAndRbacTestFixtures.menuSave(
                    null, 0L, "M", "PG兼容目录", null, "/pg-compat", null, null, 91, false
            );
            dirReq.setRedirect("/pg-compat/item");
            dirReq.setKeepAlive(false);
            dirReq.setIsExternal(false);
            dirMenuId = sysMenuService.createMenu(dirReq);

            MenuSaveRequest pageReq = OrgAndRbacTestFixtures.menuSave(
                    null, dirMenuId, "C", "PG兼容页面", "PgCompatPage", "/pg-compat/item",
                    "system/pg/index", null, 1, true
            );
            pageReq.setKeepAlive(false);
            pageReq.setIsExternal(false);
            pageMenuId = sysMenuService.createMenu(pageReq);

            final Long createdPageId = pageMenuId;
            SysMenu menuEntity = TenantContextHolder.runWithoutTenant(() -> sysMenuMapper.selectById(createdPageId));
            assertThat(menuEntity.getKeepAlive()).isEqualTo(SystemContextSupport.FLAG_FALSE);
            assertThat(menuEntity.getIsExternal()).isEqualTo(SystemContextSupport.FLAG_FALSE);
            assertThat(menuEntity.getPlatformOnly()).isEqualTo(SystemContextSupport.FLAG_TRUE);

            MenuVO menuVo = sysMenuService.getDetail(pageMenuId);
            assertThat(menuVo.getKeepAlive()).isFalse();
            assertThat(menuVo.getIsExternal()).isFalse();
            assertThat(menuVo.getPlatformOnly()).isTrue();

            pageReq.setId(pageMenuId);
            pageReq.setKeepAlive(true);
            pageReq.setPlatformOnly(false);
            sysMenuService.updateMenu(pageReq);
            MenuVO updatedMenuVo = sysMenuService.getDetail(pageMenuId);
            assertThat(updatedMenuVo.getKeepAlive()).isTrue();
            assertThat(updatedMenuVo.getPlatformOnly()).isFalse();

            // 4. SysRole.{menuCheckStrictly, deptCheckStrictly} (Integer 0/1 <-> Boolean)
            RoleSaveRequest roleReq = OrgAndRbacTestFixtures.roleSave(
                    null, "PG兼容测试角色", "pg_compat_role", List.of(1000L, 1100L, 1101L)
            );
            roleReq.setMenuCheckStrictly(false);
            roleId = sysRoleService.createRole(roleReq);

            RoleDataScopeRequest dsReq = new RoleDataScopeRequest();
            dsReq.setDataScope(DataScopeType.CUSTOM.getCode());
            dsReq.setDeptCheckStrictly(true);
            dsReq.setDeptIds(List.of(SolidConstants.DEFAULT_ROOT_DEPT_ID));
            sysRoleService.updateRoleDataScope(roleId, dsReq);

            final Long createdRoleId = roleId;
            SysRole roleEntity = TenantContextHolder.runWithTenant(
                    SolidConstants.PLATFORM_TENANT_ID,
                    () -> sysRoleMapper.selectById(createdRoleId)
            );
            assertThat(roleEntity.getMenuCheckStrictly()).isEqualTo(SystemContextSupport.FLAG_FALSE);
            assertThat(roleEntity.getDeptCheckStrictly()).isEqualTo(SystemContextSupport.FLAG_TRUE);

            RoleDetailVO roleDetail = sysRoleQueryService.getDetail(roleId);
            assertThat(roleDetail.getMenuCheckStrictly()).isFalse();
            assertThat(roleDetail.getDeptCheckStrictly()).isTrue();

            // 5. 创建含特殊 LIKE 字符与加密联系方式的测试用户，验证 LIKE ESCAPE、加密存储、下拉选项及非超管 @DataScope 分页
            UserCreateRequest userReq = new UserCreateRequest();
            userReq.setUsername("pg_probe_user");
            userReq.setNickname("PG专员_%!检");
            userReq.setPassword("Ateng@Pg2026");
            userReq.setDeptId(SolidConstants.DEFAULT_ROOT_DEPT_ID);
            userReq.setRoleIds(List.of(roleId));
            userReq.setPhone("13800138999");
            userReq.setEmail("PG.Probe@Example.COM");
            userReq.setStatus(CommonStatusEnum.NORMAL.getCode());
            userId = sysUserService.createUser(userReq);

            Map<String, Object> rawUser = jdbcTemplate.queryForMap(
                    "SELECT phone, email FROM sys_user WHERE id = ?", userId
            );
            assertThat(String.valueOf(rawUser.get("phone"))).startsWith("v1:");
            assertThat(String.valueOf(rawUser.get("email"))).startsWith("v1:");

            UserDetailVO userDetail = sysUserQueryService.getUserDetail(userId);
            assertThat(userDetail.getPhone()).isEqualTo("13800138999");
            assertThat(userDetail.getEmail()).isEqualTo("pg.probe@example.com");

            // 切换为普通用户上下文以实测非超管场景下 @DataScope 与 LIKE ESCAPE SQL
            DataPermissionContextHolder.clear();
            UserContextHolder.set(userId);
            TenantContextHolder.setTenantId(SolidConstants.PLATFORM_TENANT_ID);

            UserQueryRequest pageQuery = new UserQueryRequest();
            pageQuery.setCurrent(1L);
            pageQuery.setSize(10L);
            pageQuery.setUsername("_%!");
            PageResult<UserVO> pageResult = sysUserQueryService.pageUsers(pageQuery);
            assertThat(pageResult.getRecords())
                    .extracting(UserVO::getUsername)
                    .containsExactly("pg_probe_user");

            List<UserOptionVO> options = sysUserQueryService.listActiveUserOptions("_%!");
            assertThat(options)
                    .extracting(UserOptionVO::getUsername)
                    .containsExactly("pg_probe_user");

            // 6. PessimisticLockUtil (FOR UPDATE) 部门与字典写锁链路
            bindPlatformSuperAdmin(superAdminId);
            DeptSaveRequest deptReq = OrgAndRbacTestFixtures.deptSave(
                    null, SolidConstants.DEFAULT_ROOT_DEPT_ID, "PG悲观锁测试部", 99, null, null
            );
            deptId = sysDeptService.createDept(deptReq);
            deptReq.setId(deptId);
            deptReq.setDeptName("PG悲观锁更新部");
            sysDeptService.updateDept(deptReq);

            DictTypeSaveRequest dictTypeReq = new DictTypeSaveRequest();
            dictTypeReq.setDictName("PG兼容验证字典");
            dictTypeReq.setDictType("pg_compat_dict");
            dictTypeReq.setStatus(CommonStatusEnum.NORMAL.getCode());
            dictTypeId = sysDictService.createDictType(dictTypeReq);

            DictDataSaveRequest dictDataReq = new DictDataSaveRequest();
            dictDataReq.setDictType("pg_compat_dict");
            dictDataReq.setDictLabel("验证项");
            dictDataReq.setDictValue("yes");
            dictDataReq.setSort(1);
            dictDataReq.setIsDefault(SystemContextSupport.FLAG_TRUE);
            dictDataReq.setStatus(CommonStatusEnum.NORMAL.getCode());
            dictDataId = sysDictService.createDictData(dictDataReq);
            assertThat(dictDataId).isPositive();
        } finally {
            bindPlatformSuperAdmin(superAdminId);
            if (dictDataId != null) {
                sysDictService.deleteDictData(String.valueOf(dictDataId));
            }
            if (dictTypeId != null) {
                sysDictService.deleteDictTypes(String.valueOf(dictTypeId));
            }
            if (deptId != null) {
                sysDeptService.deleteDept(deptId);
            }
            if (userId != null) {
                sysUserService.deleteUsers(String.valueOf(userId));
            }
            if (roleId != null) {
                sysRoleService.deleteRoles(String.valueOf(roleId));
            }
            if (pageMenuId != null) {
                sysMenuService.deleteMenu(pageMenuId);
            }
            if (dirMenuId != null) {
                sysMenuService.deleteMenu(dirMenuId);
            }
            if (pkgId != null) {
                sysTenantPackageService.deletePackages(String.valueOf(pkgId));
            }
            clearContexts();
        }
    }

    private static void bindPlatformSuperAdmin(Long superAdminId) {
        TenantContextHolder.setTenantId(SolidConstants.PLATFORM_TENANT_ID);
        UserContextHolder.set(superAdminId);
        DataPermissionContextHolder.setSuperAdmin(true);
    }
}
