package io.github.atengk.solid.system.service.remote;

import com.baomidou.mybatisplus.core.MybatisConfiguration;
import com.baomidou.mybatisplus.core.metadata.TableInfoHelper;
import io.github.atengk.boot.core.context.TenantContextHolder;
import io.github.atengk.solid.common.constant.SolidConstants;
import io.github.atengk.solid.common.enums.CommonStatusEnum;
import io.github.atengk.solid.common.spi.extension.SolidExtensionDescriptor;
import io.github.atengk.solid.system.api.dto.TenantAuthDTO;
import io.github.atengk.solid.system.api.service.RemoteTenantService;
import io.github.atengk.solid.system.entity.SysMenu;
import io.github.atengk.solid.system.entity.SysTenantPackage;
import io.github.atengk.solid.system.entity.SysTenantPackageMenu;
import io.github.atengk.solid.system.mapper.SysMenuMapper;
import io.github.atengk.solid.system.mapper.SysTenantPackageMapper;
import io.github.atengk.solid.system.mapper.SysTenantPackageMenuMapper;
import io.github.atengk.solid.system.support.SystemContextSupport;
import org.apache.ibatis.builder.MapperBuilderAssistant;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.ObjectProvider;

import java.time.LocalDateTime;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

/**
 * {@link RemoteExtensionServiceImpl} 租户可用性、套餐树可达性剪枝与扩展放行单元测试。
 *
 * @author Ateng
 * @since 2026-12-03
 */
class RemoteExtensionServiceImplTest {

    @BeforeAll
    static void initTableInfo() {
        MapperBuilderAssistant assistant = new MapperBuilderAssistant(new MybatisConfiguration(), "");
        TableInfoHelper.initTableInfo(assistant, SysTenantPackage.class);
        TableInfoHelper.initTableInfo(assistant, SysTenantPackageMenu.class);
        TableInfoHelper.initTableInfo(assistant, SysMenu.class);
    }

    @AfterEach
    void clearTenant() {
        TenantContextHolder.clear();
    }

    @Test
    @DisplayName("平台默认租户 0 应当免查数据库直接归一化放行全部候选扩展")
    void shouldPassThroughNormalizedCandidatesForPlatformTenant() {
        RemoteTenantService remoteTenantService = mock(RemoteTenantService.class);
        SysTenantPackageMapper pkgMapper = mock(SysTenantPackageMapper.class);
        SysTenantPackageMenuMapper pkgMenuMapper = mock(SysTenantPackageMenuMapper.class);
        SysMenuMapper menuMapper = mock(SysMenuMapper.class);
        @SuppressWarnings("unchecked")
        ObjectProvider<SolidExtensionDescriptor> descriptorProvider = mock(ObjectProvider.class);

        RemoteExtensionServiceImpl service = new RemoteExtensionServiceImpl(
                descriptorProvider, remoteTenantService, pkgMapper, pkgMenuMapper, menuMapper
        );

        List<String> granted = service.resolveTenantGrantedExtensions(
                SolidConstants.PLATFORM_TENANT_ID,
                List.of(" NOTICE ", "notice", "File")
        );

        assertThat(granted).containsExactly("notice", "file");
        verifyNoInteractions(remoteTenantService, pkgMapper, pkgMenuMapper, menuMapper);
    }

    @Test
    @DisplayName("租户不存在、已停用、已过期或未绑定套餐时应当全部拒绝受门禁扩展")
    void shouldReturnEmptyForUnavailableOrPackagelessTenant() {
        RemoteTenantService remoteTenantService = mock(RemoteTenantService.class);
        SysTenantPackageMapper pkgMapper = mock(SysTenantPackageMapper.class);
        SysTenantPackageMenuMapper pkgMenuMapper = mock(SysTenantPackageMenuMapper.class);
        SysMenuMapper menuMapper = mock(SysMenuMapper.class);
        @SuppressWarnings("unchecked")
        ObjectProvider<SolidExtensionDescriptor> descriptorProvider = mock(ObjectProvider.class);

        RemoteExtensionServiceImpl service = new RemoteExtensionServiceImpl(
                descriptorProvider, remoteTenantService, pkgMapper, pkgMenuMapper, menuMapper
        );

        when(remoteTenantService.getTenantById(1001L)).thenReturn(null);
        when(remoteTenantService.getTenantById(1002L)).thenReturn(TenantAuthDTO.builder()
                .tenantId(1002L)
                .status(CommonStatusEnum.DISABLED.getCode())
                .packageId(500L)
                .build());
        when(remoteTenantService.getTenantById(1003L)).thenReturn(TenantAuthDTO.builder()
                .tenantId(1003L)
                .status(CommonStatusEnum.NORMAL.getCode())
                .expireTime(LocalDateTime.now().minusMinutes(1))
                .packageId(500L)
                .build());
        when(remoteTenantService.getTenantById(1004L)).thenReturn(TenantAuthDTO.builder()
                .tenantId(1004L)
                .status(CommonStatusEnum.NORMAL.getCode())
                .packageId(null)
                .build());

        List<String> candidates = List.of("notice");
        assertThat(service.resolveTenantGrantedExtensions(1001L, candidates)).isEmpty();
        assertThat(service.resolveTenantGrantedExtensions(1002L, candidates)).isEmpty();
        assertThat(service.resolveTenantGrantedExtensions(1003L, candidates)).isEmpty();
        assertThat(service.resolveTenantGrantedExtensions(1004L, candidates)).isEmpty();
        verifyNoInteractions(pkgMapper, pkgMenuMapper, menuMapper);
    }

    @Test
    @DisplayName("应当对齐菜单树级联剪枝停用目录、platformOnly 祖先及空目录，并支持半选目录透传")
    void shouldPruneDisabledPlatformAncestorsAndEmptyDirectoriesWhileSupportingSemiSelectedPackage() {
        RemoteTenantService remoteTenantService = mock(RemoteTenantService.class);
        SysTenantPackageMapper pkgMapper = mock(SysTenantPackageMapper.class);
        SysTenantPackageMenuMapper pkgMenuMapper = mock(SysTenantPackageMenuMapper.class);
        SysMenuMapper menuMapper = mock(SysMenuMapper.class);
        @SuppressWarnings("unchecked")
        ObjectProvider<SolidExtensionDescriptor> descriptorProvider = mock(ObjectProvider.class);

        when(remoteTenantService.getTenantById(2001L)).thenReturn(TenantAuthDTO.builder()
                .tenantId(2001L)
                .status(CommonStatusEnum.NORMAL.getCode())
                .packageId(600L)
                .build());
        SysTenantPackage pkg = new SysTenantPackage();
        pkg.setId(600L);
        when(pkgMapper.selectById(600L)).thenReturn(pkg);

        // 套餐半选绑定：不包含目录 10，仅包含 11、12、21、31、40、42（其中 41 未绑定且 20/30 为坏祖先）
        when(pkgMenuMapper.selectList(any())).thenReturn(List.of(
                packageMenu(600L, 11L),
                packageMenu(600L, 12L),
                packageMenu(600L, 21L),
                packageMenu(600L, 31L),
                packageMenu(600L, 40L),
                packageMenu(600L, 42L)
        ));

        when(menuMapper.selectList(any())).thenReturn(List.of(
                menu(10L, 0L, "M", CommonStatusEnum.NORMAL.getCode(), SystemContextSupport.FLAG_FALSE, "/ext-dir", null, null),
                menu(11L, 10L, "C", CommonStatusEnum.NORMAL.getCode(), SystemContextSupport.FLAG_FALSE, "/ext/notice", "ext/notice/index", null),
                menu(12L, 11L, "F", CommonStatusEnum.NORMAL.getCode(), SystemContextSupport.FLAG_FALSE, null, null, "ext:audit:export"),

                menu(20L, 0L, "M", CommonStatusEnum.DISABLED.getCode(), SystemContextSupport.FLAG_FALSE, "/bad-dir", null, null),
                menu(21L, 20L, "C", CommonStatusEnum.NORMAL.getCode(), SystemContextSupport.FLAG_FALSE, "/ext/hidden-dir", null, null),

                menu(30L, 0L, "M", CommonStatusEnum.NORMAL.getCode(), SystemContextSupport.FLAG_TRUE, "/plat-dir", null, null),
                menu(31L, 30L, "C", CommonStatusEnum.NORMAL.getCode(), SystemContextSupport.FLAG_FALSE, "/ext/platform-child", null, null),

                menu(40L, 0L, "M", CommonStatusEnum.NORMAL.getCode(), SystemContextSupport.FLAG_FALSE, "/ext/empty-dir", null, null),
                menu(41L, 40L, "C", CommonStatusEnum.NORMAL.getCode(), SystemContextSupport.FLAG_FALSE, "/ext/unbound", null, null),
                menu(42L, 41L, "F", CommonStatusEnum.NORMAL.getCode(), SystemContextSupport.FLAG_FALSE, null, null, "ext:orphan-btn:use")
        ));

        RemoteExtensionServiceImpl service = new RemoteExtensionServiceImpl(
                descriptorProvider, remoteTenantService, pkgMapper, pkgMenuMapper, menuMapper
        );

        List<String> granted = service.resolveTenantGrantedExtensions(
                2001L,
                List.of("notice", "audit", "hidden-dir", "platform-child", "empty-dir", "unbound", "orphan-btn")
        );

        assertThat(granted).containsExactly("notice", "audit");
    }

    private static SysTenantPackageMenu packageMenu(long packageId, long menuId) {
        SysTenantPackageMenu pm = new SysTenantPackageMenu();
        pm.setPackageId(packageId);
        pm.setMenuId(menuId);
        return pm;
    }

    private static SysMenu menu(
            long id,
            long parentId,
            String menuType,
            int status,
            int platformOnly,
            String path,
            String component,
            String perms
    ) {
        SysMenu menu = new SysMenu();
        menu.setId(id);
        menu.setParentId(parentId);
        menu.setMenuType(menuType);
        menu.setStatus(status);
        menu.setPlatformOnly(platformOnly);
        menu.setPath(path);
        menu.setComponent(component);
        menu.setPerms(perms);
        return menu;
    }
}
