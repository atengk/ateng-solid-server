package io.github.atengk.solid.system.service.remote;

import com.baomidou.mybatisplus.core.MybatisConfiguration;
import com.baomidou.mybatisplus.core.metadata.TableInfoHelper;
import io.github.atengk.solid.common.constant.SolidConstants;
import io.github.atengk.solid.common.enums.CommonStatusEnum;
import io.github.atengk.solid.common.properties.SolidTenantProperties;
import io.github.atengk.solid.common.spi.extension.SolidExtensionDescriptor;
import io.github.atengk.solid.system.api.dto.ActorExecutionCheckDTO;
import io.github.atengk.solid.system.api.dto.TenantAuthDTO;
import io.github.atengk.solid.system.api.service.RemoteTenantService;
import io.github.atengk.solid.system.entity.SysMenu;
import io.github.atengk.solid.system.entity.SysRole;
import io.github.atengk.solid.system.entity.SysRoleMenu;
import io.github.atengk.solid.system.entity.SysTenantPackage;
import io.github.atengk.solid.system.entity.SysTenantPackageMenu;
import io.github.atengk.solid.system.entity.SysUser;
import io.github.atengk.solid.system.mapper.SysMenuMapper;
import io.github.atengk.solid.system.mapper.SysRoleMapper;
import io.github.atengk.solid.system.mapper.SysRoleMenuMapper;
import io.github.atengk.solid.system.mapper.SysTenantPackageMapper;
import io.github.atengk.solid.system.mapper.SysTenantPackageMenuMapper;
import io.github.atengk.solid.system.mapper.SysUserMapper;
import io.github.atengk.solid.system.mapper.SysUserRoleMapper;
import io.github.atengk.solid.system.support.ExtensionMenuSupport;
import org.apache.ibatis.builder.MapperBuilderAssistant;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.support.StaticListableBeanFactory;

import java.time.LocalDateTime;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

/**
 * {@link RemotePermissionServiceImpl#checkActorExecution} 异步开跑前零密文安全复核全分支单元测试。
 *
 * @author Ateng
 * @since 2026-12-15
 */
class RemotePermissionServiceImplTest {

    @BeforeAll
    static void initMybatisPlusTableInfo() {
        MapperBuilderAssistant assistant = new MapperBuilderAssistant(new MybatisConfiguration(), "");
        for (Class<?> entityClass : List.of(
                SysUser.class, SysMenu.class, SysRole.class, SysRoleMenu.class,
                SysTenantPackage.class, SysTenantPackageMenu.class
        )) {
            if (TableInfoHelper.getTableInfo(entityClass) == null) {
                TableInfoHelper.initTableInfo(assistant, entityClass);
            }
        }
    }

    @Test
    @DisplayName("入参为空、用户不存在或已停用时应当直接返回 INACTIVE 且不加载角色菜单")
    void shouldRejectNullParamsMissingUserOrDisabledUser() {
        TestFixtures fixtures = newFixtures(true);

        assertThat(fixtures.service().checkActorExecution(null, 0L, 1L, "system:user:export"))
                .isEqualTo(ActorExecutionCheckDTO.INACTIVE);
        assertThat(fixtures.service().checkActorExecution(0L, null, 1L, "system:user:export"))
                .isEqualTo(ActorExecutionCheckDTO.INACTIVE);
        assertThat(fixtures.service().checkActorExecution(0L, 0L, null, "system:user:export"))
                .isEqualTo(ActorExecutionCheckDTO.INACTIVE);

        when(fixtures.sysUserMapper().selectOne(any())).thenReturn(null);
        assertThat(fixtures.service().checkActorExecution(100L, 100L, 2001L, "system:user:export"))
                .isEqualTo(ActorExecutionCheckDTO.INACTIVE);

        SysUser disabledUser = new SysUser();
        disabledUser.setId(2001L);
        disabledUser.setStatus(CommonStatusEnum.DISABLED.getCode());
        when(fixtures.sysUserMapper().selectOne(any())).thenReturn(disabledUser);
        assertThat(fixtures.service().checkActorExecution(100L, 100L, 2001L, "system:user:export"))
                .isEqualTo(ActorExecutionCheckDTO.INACTIVE);

        verifyNoInteractions(fixtures.sysUserRoleMapper());
    }

    @Test
    @DisplayName("非平台超管跨租户请求应当直接拒止，平台 super_admin 观察态跨租户应当放行")
    void shouldRejectNonSuperAdminCrossTenantAndAllowPlatformSuperAdmin() {
        TestFixtures fixtures = newFixtures(true);
        SysUser activeUser = activeUser(2001L);
        when(fixtures.sysUserMapper().selectOne(any())).thenReturn(activeUser);

        SysRole normalRole = role(10L, "tenant_admin");
        when(fixtures.sysUserRoleMapper().selectActiveRolesByUserId(0L, 2001L)).thenReturn(List.of(normalRole));

        ActorExecutionCheckDTO crossDenied = fixtures.service().checkActorExecution(
                100L, 200L, 2001L, "system:user:export"
        );
        assertThat(crossDenied).isEqualTo(new ActorExecutionCheckDTO(true, false, false));

        ActorExecutionCheckDTO platformNonSuperCrossDenied = fixtures.service().checkActorExecution(
                0L, 200L, 2001L, "system:user:export"
        );
        assertThat(platformNonSuperCrossDenied).isEqualTo(new ActorExecutionCheckDTO(true, false, false));

        SysRole superAdminRole = role(1L, SolidConstants.SUPER_ADMIN_ROLE);
        when(fixtures.sysUserRoleMapper().selectActiveRolesByUserId(0L, 1L)).thenReturn(List.of(superAdminRole));
        when(fixtures.sysUserMapper().selectOne(any())).thenReturn(activeUser(1L));

        ActorExecutionCheckDTO superCrossAllowed = fixtures.service().checkActorExecution(
                0L, 200L, 1L, "system:user:export"
        );
        assertThat(superCrossAllowed).isEqualTo(new ActorExecutionCheckDTO(true, true, true));
    }

    @Test
    @DisplayName("普通用户应当同时受角色授权、租户套餐与停用扩展剪枝约束并支持通配符匹配")
    void shouldCheckRolePackageDisabledExtensionAndWildcardPermissions() {
        TestFixtures fixtures = newFixtures(true);
        when(fixtures.sysUserMapper().selectOne(any())).thenReturn(activeUser(3001L));

        SysRole role = role(20L, "dept_ops");
        when(fixtures.sysUserRoleMapper().selectActiveRolesByUserId(100L, 3001L)).thenReturn(List.of(role));

        SysRoleMenu userExportRm = roleMenu(20L, 1104L);
        SysRoleMenu outOfPackageRm = roleMenu(20L, 1201L);
        SysRoleMenu disabledExtRm = roleMenu(20L, 58001L);
        when(fixtures.sysRoleMenuMapper().selectList(any()))
                .thenReturn(List.of(userExportRm, outOfPackageRm, disabledExtRm));

        TenantAuthDTO tenant = TenantAuthDTO.builder()
                .tenantId(100L)
                .tenantCode("T100")
                .status(CommonStatusEnum.NORMAL.getCode())
                .packageId(88L)
                .expireTime(LocalDateTime.now().plusDays(1))
                .build();
        when(fixtures.remoteTenantService().getTenantById(100L)).thenReturn(tenant);

        SysTenantPackage pkg = new SysTenantPackage();
        pkg.setId(88L);
        pkg.setStatus(CommonStatusEnum.NORMAL.getCode());
        when(fixtures.sysTenantPackageMapper().selectById(88L)).thenReturn(pkg);
        when(fixtures.sysTenantPackageMenuMapper().selectList(any())).thenReturn(List.of(
                packageMenu(88L, 1000L),
                packageMenu(88L, 1100L),
                packageMenu(88L, 1104L),
                packageMenu(88L, 58000L),
                packageMenu(88L, 58001L)
        ));

        SysMenu sysDir = menu(1000L, 0L, "M", "/system", null, null);
        SysMenu userPage = menu(1100L, 1000L, "C", "/system/user", "system/user/index", "system:user:list");
        SysMenu exportBtn = menu(1104L, 1100L, "F", null, null, "system:user:*");
        SysMenu outOfPkgBtn = menu(1201L, 1000L, "F", null, null, "system:role:list");
        SysMenu disabledExtPage = menu(58000L, 0L, "C", "/ext/task-center", "ext/task-center/index", null);
        SysMenu disabledExtBtn = menu(58001L, 58000L, "F", null, null, "ext:task-center:list");
        when(fixtures.sysMenuMapper().selectList(any())).thenReturn(
                List.of(sysDir, userPage, exportBtn, outOfPkgBtn, disabledExtPage, disabledExtBtn)
        );

        assertThat(fixtures.service().checkActorExecution(100L, 100L, 3001L, "system:user:export"))
                .isEqualTo(new ActorExecutionCheckDTO(true, false, true));
        assertThat(fixtures.service().checkActorExecution(100L, 100L, 3001L, "system:role:list"))
                .isEqualTo(new ActorExecutionCheckDTO(true, false, false));
        assertThat(fixtures.service().checkActorExecution(100L, 100L, 3001L, "ext:task-center:list"))
                .isEqualTo(new ActorExecutionCheckDTO(true, false, false));
        assertThat(fixtures.service().checkActorExecution(100L, 100L, 3001L, ""))
                .isEqualTo(new ActorExecutionCheckDTO(true, false, true));
    }

    private static TestFixtures newFixtures(boolean tenantEnabled) {
        SysUserRoleMapper userRoleMapper = mock(SysUserRoleMapper.class);
        SysRoleMapper roleMapper = mock(SysRoleMapper.class);
        SysRoleMenuMapper roleMenuMapper = mock(SysRoleMenuMapper.class);
        SysMenuMapper menuMapper = mock(SysMenuMapper.class);
        SysTenantPackageMapper packageMapper = mock(SysTenantPackageMapper.class);
        SysTenantPackageMenuMapper packageMenuMapper = mock(SysTenantPackageMenuMapper.class);
        RemoteTenantService tenantService = mock(RemoteTenantService.class);
        SysUserMapper userMapper = mock(SysUserMapper.class);

        SolidTenantProperties tenantProps = new SolidTenantProperties();
        tenantProps.setEnabled(tenantEnabled);

        ExtensionMenuSupport extSupport = new ExtensionMenuSupport(
                new StaticListableBeanFactory().getBeanProvider(SolidExtensionDescriptor.class),
                menuMapper
        );
        RemotePermissionServiceImpl service = new RemotePermissionServiceImpl(
                userRoleMapper,
                roleMapper,
                roleMenuMapper,
                menuMapper,
                packageMapper,
                packageMenuMapper,
                tenantService,
                tenantProps,
                extSupport,
                userMapper
        );
        return new TestFixtures(
                service, userRoleMapper, roleMenuMapper, menuMapper,
                packageMapper, packageMenuMapper, tenantService, userMapper
        );
    }

    private static SysUser activeUser(Long userId) {
        SysUser user = new SysUser();
        user.setId(userId);
        user.setStatus(CommonStatusEnum.NORMAL.getCode());
        return user;
    }

    private static SysRole role(Long id, String roleKey) {
        SysRole role = new SysRole();
        role.setId(id);
        role.setRoleKey(roleKey);
        role.setStatus(CommonStatusEnum.NORMAL.getCode());
        return role;
    }

    private static SysRoleMenu roleMenu(Long roleId, Long menuId) {
        SysRoleMenu rm = new SysRoleMenu();
        rm.setRoleId(roleId);
        rm.setMenuId(menuId);
        return rm;
    }

    private static SysTenantPackageMenu packageMenu(Long packageId, Long menuId) {
        SysTenantPackageMenu pm = new SysTenantPackageMenu();
        pm.setPackageId(packageId);
        pm.setMenuId(menuId);
        return pm;
    }

    private static SysMenu menu(Long id, Long parentId, String type, String path, String component, String perms) {
        SysMenu menu = new SysMenu();
        menu.setId(id);
        menu.setParentId(parentId);
        menu.setMenuType(type);
        menu.setTitle("菜单" + id);
        menu.setPath(path);
        menu.setComponent(component);
        menu.setPerms(perms);
        menu.setStatus(CommonStatusEnum.NORMAL.getCode());
        menu.setVisible(0);
        menu.setPlatformOnly(0);
        return menu;
    }

    private record TestFixtures(
            RemotePermissionServiceImpl service,
            SysUserRoleMapper sysUserRoleMapper,
            SysRoleMenuMapper sysRoleMenuMapper,
            SysMenuMapper sysMenuMapper,
            SysTenantPackageMapper sysTenantPackageMapper,
            SysTenantPackageMenuMapper sysTenantPackageMenuMapper,
            RemoteTenantService remoteTenantService,
            SysUserMapper sysUserMapper
    ) {
    }
}
