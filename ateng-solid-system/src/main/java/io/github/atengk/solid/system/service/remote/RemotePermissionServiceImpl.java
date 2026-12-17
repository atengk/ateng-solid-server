package io.github.atengk.solid.system.service.remote;

import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import io.github.atengk.boot.core.context.TenantContextHolder;
import io.github.atengk.boot.mybatisplus.context.DataPermissionContextHolder;
import io.github.atengk.solid.common.constant.SolidConstants;
import io.github.atengk.solid.common.enums.CommonStatusEnum;
import io.github.atengk.solid.common.properties.SolidTenantProperties;
import io.github.atengk.solid.common.spi.i18n.NoopSolidI18nTranslator;
import io.github.atengk.solid.common.spi.i18n.SolidI18nTranslator;
import io.github.atengk.solid.system.api.dto.ActorExecutionCheckDTO;
import io.github.atengk.solid.system.api.dto.RouteMenuDTO;
import io.github.atengk.solid.system.api.dto.TenantAuthDTO;
import io.github.atengk.solid.system.api.enums.MenuTypeEnum;
import io.github.atengk.solid.system.api.service.RemotePermissionService;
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
import io.github.atengk.solid.system.support.MenuTreeSupport;
import io.github.atengk.solid.system.support.SystemContextSupport;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;
import org.springframework.util.CollectionUtils;
import org.springframework.util.StringUtils;

import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

/**
 * 角色、权限标识与动态路由菜单跨模块远程服务实现，完整落实平台超管特权、跨租户纵深防越权、停用子树级联剪枝及空目录裁剪。
 *
 * @author Ateng
 * @since 2026-11-25
 */
@Service
public class RemotePermissionServiceImpl implements RemotePermissionService {

    private static final String MENU_TITLE_KEY_PREFIX = "menu.";
    private static final String MENU_TITLE_KEY_SUFFIX = ".title";

    private final SysUserRoleMapper sysUserRoleMapper;
    private final SysRoleMapper sysRoleMapper;
    private final SysRoleMenuMapper sysRoleMenuMapper;
    private final SysMenuMapper sysMenuMapper;
    private final SysTenantPackageMapper sysTenantPackageMapper;
    private final SysTenantPackageMenuMapper sysTenantPackageMenuMapper;
    private final RemoteTenantService remoteTenantService;
    private final SolidTenantProperties tenantProperties;
    private final ExtensionMenuSupport extensionMenuSupport;
    private final SysUserMapper sysUserMapper;
    private final SolidI18nTranslator solidI18nTranslator;

    /**
     * 完整依赖构造器（未提供翻译口时兜底使用空操作降级实现）。
     *
     * @param sysUserRoleMapper          用户角色关联 Mapper
     * @param sysRoleMapper              角色 Mapper
     * @param sysRoleMenuMapper          角色菜单关联 Mapper
     * @param sysMenuMapper              菜单 Mapper
     * @param sysTenantPackageMapper     租户套餐 Mapper
     * @param sysTenantPackageMenuMapper 租户套餐菜单关联 Mapper
     * @param remoteTenantService        远程租户查询服务
     * @param tenantProperties           租户配置属性
     * @param extensionMenuSupport       扩展菜单可见性支撑
     * @param sysUserMapper              用户 Mapper
     * @param solidI18nTranslator        动态翻译口 SPI（为空时自动回退 {@link NoopSolidI18nTranslator}）
     */
    @Autowired
    public RemotePermissionServiceImpl(
            SysUserRoleMapper sysUserRoleMapper,
            SysRoleMapper sysRoleMapper,
            SysRoleMenuMapper sysRoleMenuMapper,
            SysMenuMapper sysMenuMapper,
            SysTenantPackageMapper sysTenantPackageMapper,
            SysTenantPackageMenuMapper sysTenantPackageMenuMapper,
            RemoteTenantService remoteTenantService,
            SolidTenantProperties tenantProperties,
            ExtensionMenuSupport extensionMenuSupport,
            SysUserMapper sysUserMapper,
            SolidI18nTranslator solidI18nTranslator
    ) {
        this.sysUserRoleMapper = sysUserRoleMapper;
        this.sysRoleMapper = sysRoleMapper;
        this.sysRoleMenuMapper = sysRoleMenuMapper;
        this.sysMenuMapper = sysMenuMapper;
        this.sysTenantPackageMapper = sysTenantPackageMapper;
        this.sysTenantPackageMenuMapper = sysTenantPackageMenuMapper;
        this.remoteTenantService = remoteTenantService;
        this.tenantProperties = tenantProperties;
        this.extensionMenuSupport = extensionMenuSupport;
        this.sysUserMapper = sysUserMapper;
        this.solidI18nTranslator = solidI18nTranslator != null
                ? solidI18nTranslator
                : new NoopSolidI18nTranslator();
    }

    /**
     * 向下兼容的 10 参构造器（缺省禁用动态翻译）。
     *
     * @param sysUserRoleMapper          用户角色关联 Mapper
     * @param sysRoleMapper              角色 Mapper
     * @param sysRoleMenuMapper          角色菜单关联 Mapper
     * @param sysMenuMapper              菜单 Mapper
     * @param sysTenantPackageMapper     租户套餐 Mapper
     * @param sysTenantPackageMenuMapper 租户套餐菜单关联 Mapper
     * @param remoteTenantService        远程租户查询服务
     * @param tenantProperties           租户配置属性
     * @param extensionMenuSupport       扩展菜单可见性支撑
     * @param sysUserMapper              用户 Mapper
     */
    public RemotePermissionServiceImpl(
            SysUserRoleMapper sysUserRoleMapper,
            SysRoleMapper sysRoleMapper,
            SysRoleMenuMapper sysRoleMenuMapper,
            SysMenuMapper sysMenuMapper,
            SysTenantPackageMapper sysTenantPackageMapper,
            SysTenantPackageMenuMapper sysTenantPackageMenuMapper,
            RemoteTenantService remoteTenantService,
            SolidTenantProperties tenantProperties,
            ExtensionMenuSupport extensionMenuSupport,
            SysUserMapper sysUserMapper
    ) {
        this(
                sysUserRoleMapper,
                sysRoleMapper,
                sysRoleMenuMapper,
                sysMenuMapper,
                sysTenantPackageMapper,
                sysTenantPackageMenuMapper,
                remoteTenantService,
                tenantProperties,
                extensionMenuSupport,
                sysUserMapper,
                new NoopSolidI18nTranslator()
        );
    }

    @Override
    public List<String> getRoleKeysByUserId(Long tenantId, Long userId) {
        if (tenantId == null || userId == null) {
            return Collections.emptyList();
        }
        List<SysRole> roles = TenantContextHolder.runWithTenant(
                tenantId,
                () -> sysUserRoleMapper.selectActiveRolesByUserId(tenantId, userId)
        );
        if (CollectionUtils.isEmpty(roles)) {
            return Collections.emptyList();
        }
        List<String> keys = roles.stream()
                .map(SysRole::getRoleKey)
                .filter(StringUtils::hasText)
                .map(String::trim)
                .distinct()
                .toList();
        return keys.isEmpty() ? Collections.emptyList() : keys;
    }

    @Override
    public List<String> getPermissionsByRoleKey(Long tenantId, String roleKey) {
        if (tenantId == null || !StringUtils.hasText(roleKey)) {
            return Collections.emptyList();
        }
        String normalizedRoleKey = roleKey.trim();
        SysRole role = findActiveRoleByKey(tenantId, normalizedRoleKey);
        if (role == null) {
            return Collections.emptyList();
        }
        if (SolidConstants.PLATFORM_TENANT_ID.equals(tenantId)
                && SolidConstants.SUPER_ADMIN_ROLE.equals(normalizedRoleKey)) {
            return List.of("*:*:*");
        }

        Set<Long> roleMenuIds = loadRoleMenuIds(tenantId, List.of(role.getId()));
        if (roleMenuIds.isEmpty()) {
            return Collections.emptyList();
        }

        boolean platformView = SolidConstants.PLATFORM_TENANT_ID.equals(tenantId);
        Set<Long> packageMenuIds = platformView ? Collections.emptySet() : loadActiveTenantPackageMenuIds(tenantId);
        if (!platformView && packageMenuIds.isEmpty()) {
            return Collections.emptyList();
        }

        boolean tenantEnabled = tenantProperties != null && tenantProperties.isEnabled();
        MenuFilterContext ctx = buildMenuFilterContext(
                roleMenuIds,
                packageMenuIds,
                false,
                platformView,
                tenantEnabled
        );
        List<String> permissions = new ArrayList<>();
        collectReachablePermissions(0L, ctx, permissions, new HashSet<>());
        return permissions.isEmpty() ? Collections.emptyList() : permissions.stream().distinct().toList();
    }

    @Override
    public List<String> getDirectPermissionsByUserId(Long tenantId, Long userId) {
        return Collections.emptyList();
    }

    @Override
    public List<RouteMenuDTO> getRouteMenusByUserId(
            Long ownerTenantId,
            Long effectiveTenantId,
            Long userId,
            boolean superAdmin,
            boolean tenantEnabled
    ) {
        if (effectiveTenantId == null || userId == null) {
            return Collections.emptyList();
        }
        if (!superAdmin && (ownerTenantId == null || !Objects.equals(ownerTenantId, effectiveTenantId))) {
            return Collections.emptyList();
        }

        boolean platformView = SolidConstants.PLATFORM_TENANT_ID.equals(effectiveTenantId);
        Set<Long> packageMenuIds = platformView ? Collections.emptySet() : loadActiveTenantPackageMenuIds(effectiveTenantId);
        if (!platformView && packageMenuIds.isEmpty()) {
            return Collections.emptyList();
        }

        Set<Long> roleMenuIds = superAdmin ? Collections.emptySet() : loadUserActiveRoleMenuIds(effectiveTenantId, userId);
        if (!superAdmin && roleMenuIds.isEmpty()) {
            return Collections.emptyList();
        }

        MenuFilterContext ctx = buildMenuFilterContext(
                roleMenuIds,
                packageMenuIds,
                superAdmin,
                platformView,
                tenantEnabled
        );
        List<RouteMenuDTO> routes = buildFilteredSubtree(0L, ctx, new HashSet<>());
        return translateRouteMenus(routes);
    }

    @Override
    public ActorExecutionCheckDTO checkActorExecution(
            Long ownerTenantId,
            Long effectiveTenantId,
            Long userId,
            String requiredPermission
    ) {
        if (ownerTenantId == null || effectiveTenantId == null || userId == null) {
            return ActorExecutionCheckDTO.INACTIVE;
        }
        SysUser actor = DataPermissionContextHolder.runWithoutPermission(() ->
                TenantContextHolder.runWithTenant(ownerTenantId, () -> sysUserMapper.selectOne(
                        Wrappers.<SysUser>lambdaQuery()
                                .select(SysUser::getId, SysUser::getStatus)
                                .eq(SysUser::getTenantId, ownerTenantId)
                                .eq(SysUser::getId, userId)
                ))
        );
        if (actor == null || !CommonStatusEnum.NORMAL.getCode().equals(actor.getStatus())) {
            return ActorExecutionCheckDTO.INACTIVE;
        }

        boolean superAdmin = SolidConstants.PLATFORM_TENANT_ID.equals(ownerTenantId)
                && hasActiveSuperAdminRole(userId);
        if (!Objects.equals(ownerTenantId, effectiveTenantId) && !superAdmin) {
            return new ActorExecutionCheckDTO(true, false, false);
        }
        if (!StringUtils.hasText(requiredPermission)) {
            return new ActorExecutionCheckDTO(true, superAdmin, true);
        }
        if (superAdmin) {
            return new ActorExecutionCheckDTO(true, true, true);
        }

        Set<Long> roleMenuIds = DataPermissionContextHolder.runWithoutPermission(
                () -> loadUserActiveRoleMenuIds(effectiveTenantId, userId)
        );
        if (roleMenuIds.isEmpty()) {
            return new ActorExecutionCheckDTO(true, false, false);
        }
        boolean platformView = SolidConstants.PLATFORM_TENANT_ID.equals(effectiveTenantId);
        Set<Long> packageMenuIds = platformView
                ? Collections.emptySet()
                : loadActiveTenantPackageMenuIds(effectiveTenantId);
        if (!platformView && packageMenuIds.isEmpty()) {
            return new ActorExecutionCheckDTO(true, false, false);
        }

        boolean tenantEnabled = tenantProperties != null && tenantProperties.isEnabled();
        MenuFilterContext ctx = buildMenuFilterContext(
                roleMenuIds,
                packageMenuIds,
                false,
                platformView,
                tenantEnabled
        );
        List<String> permissions = new ArrayList<>();
        collectReachablePermissions(0L, ctx, permissions, new HashSet<>());
        String targetPermission = requiredPermission.trim();
        boolean permitted = permissions.stream()
                .anyMatch(granted -> matchesPermissionPattern(granted, targetPermission));
        return new ActorExecutionCheckDTO(true, false, permitted);
    }

    private boolean hasActiveSuperAdminRole(Long userId) {
        List<SysRole> roles = DataPermissionContextHolder.runWithoutPermission(() ->
                TenantContextHolder.runWithTenant(
                        SolidConstants.PLATFORM_TENANT_ID,
                        () -> sysUserRoleMapper.selectActiveRolesByUserId(SolidConstants.PLATFORM_TENANT_ID, userId)
                )
        );
        if (CollectionUtils.isEmpty(roles)) {
            return false;
        }
        return roles.stream()
                .filter(Objects::nonNull)
                .map(SysRole::getRoleKey)
                .filter(StringUtils::hasText)
                .map(String::trim)
                .anyMatch(SolidConstants.SUPER_ADMIN_ROLE::equals);
    }

    private static boolean matchesPermissionPattern(String grantedPattern, String requiredPermission) {
        if (!StringUtils.hasText(grantedPattern) || !StringUtils.hasText(requiredPermission)) {
            return false;
        }
        String pattern = grantedPattern.trim();
        if (pattern.equals(requiredPermission) || "*:*:*".equals(pattern) || "*".equals(pattern)) {
            return true;
        }
        return pattern.contains("*") && wildcardMatch(pattern, requiredPermission);
    }

    private static boolean wildcardMatch(String pattern, String target) {
        int p = 0;
        int t = 0;
        int starIdx = -1;
        int matchIdx = 0;
        while (t < target.length()) {
            if (p < pattern.length() && pattern.charAt(p) == target.charAt(t)) {
                p++;
                t++;
            } else if (p < pattern.length() && pattern.charAt(p) == '*') {
                starIdx = p;
                matchIdx = t;
                p++;
            } else if (starIdx != -1) {
                p = starIdx + 1;
                matchIdx++;
                t = matchIdx;
            } else {
                return false;
            }
        }
        while (p < pattern.length() && pattern.charAt(p) == '*') {
            p++;
        }
        return p == pattern.length();
    }

    private SysRole findActiveRoleByKey(Long tenantId, String roleKey) {
        return TenantContextHolder.runWithTenant(tenantId, () -> sysRoleMapper.selectOne(
                Wrappers.<SysRole>lambdaQuery()
                        .eq(SysRole::getTenantId, tenantId)
                        .eq(SysRole::getRoleKey, roleKey)
                        .eq(SysRole::getStatus, CommonStatusEnum.NORMAL.getCode())
        ));
    }

    private Set<Long> loadUserActiveRoleMenuIds(Long tenantId, Long userId) {
        List<SysRole> activeRoles = TenantContextHolder.runWithTenant(
                tenantId,
                () -> sysUserRoleMapper.selectActiveRolesByUserId(tenantId, userId)
        );
        if (CollectionUtils.isEmpty(activeRoles)) {
            return Collections.emptySet();
        }
        List<Long> roleIds = activeRoles.stream().map(SysRole::getId).filter(Objects::nonNull).toList();
        return roleIds.isEmpty() ? Collections.emptySet() : loadRoleMenuIds(tenantId, roleIds);
    }

    private Set<Long> loadRoleMenuIds(Long tenantId, List<Long> roleIds) {
        List<SysRoleMenu> roleMenus = TenantContextHolder.runWithTenant(tenantId, () -> sysRoleMenuMapper.selectList(
                Wrappers.<SysRoleMenu>lambdaQuery()
                        .select(SysRoleMenu::getMenuId)
                        .eq(SysRoleMenu::getTenantId, tenantId)
                        .in(SysRoleMenu::getRoleId, roleIds)
        ));
        if (CollectionUtils.isEmpty(roleMenus)) {
            return Collections.emptySet();
        }
        Set<Long> menuIds = new HashSet<>(roleMenus.size());
        for (SysRoleMenu rm : roleMenus) {
            if (rm.getMenuId() != null) {
                menuIds.add(rm.getMenuId());
            }
        }
        return menuIds.isEmpty() ? Collections.emptySet() : menuIds;
    }

    private Set<Long> loadActiveTenantPackageMenuIds(Long tenantId) {
        TenantAuthDTO tenant = remoteTenantService.getTenantById(tenantId);
        if (tenant == null || !tenant.isAvailableAt(LocalDateTime.now()) || tenant.getPackageId() == null) {
            return Collections.emptySet();
        }
        return TenantContextHolder.runWithoutTenant(() -> {
            // 停用套餐仅禁用后续新建/换套餐新选，严禁中断已绑定该套餐的存量租户继续运行
            SysTenantPackage pkg = sysTenantPackageMapper.selectById(tenant.getPackageId());
            if (pkg == null) {
                return Collections.emptySet();
            }
            List<SysTenantPackageMenu> packageMenus = sysTenantPackageMenuMapper.selectList(
                    Wrappers.<SysTenantPackageMenu>lambdaQuery()
                            .select(SysTenantPackageMenu::getMenuId)
                            .eq(SysTenantPackageMenu::getPackageId, pkg.getId())
            );
            if (CollectionUtils.isEmpty(packageMenus)) {
                return Collections.emptySet();
            }
            Set<Long> menuIds = new HashSet<>(packageMenus.size());
            for (SysTenantPackageMenu pm : packageMenus) {
                if (pm.getMenuId() != null) {
                    menuIds.add(pm.getMenuId());
                }
            }
            return menuIds.isEmpty() ? Collections.emptySet() : menuIds;
        });
    }

    private MenuFilterContext buildMenuFilterContext(
            Set<Long> roleMenuIds,
            Set<Long> packageMenuIds,
            boolean superAdmin,
            boolean platformView,
            boolean tenantEnabled
    ) {
        List<SysMenu> allMenus = SystemContextSupport.safeList(TenantContextHolder.runWithoutTenant(
                () -> sysMenuMapper.selectList(
                        Wrappers.<SysMenu>lambdaQuery()
                                .orderByAsc(SysMenu::getSort)
                                .orderByAsc(SysMenu::getId)
                )
        ));
        return new MenuFilterContext(
                MenuTreeSupport.groupByParentId(allMenus),
                extensionMenuSupport.resolveDisabledExtensionHiddenMenuIds(allMenus),
                roleMenuIds,
                packageMenuIds,
                superAdmin,
                platformView,
                tenantEnabled
        );
    }

    private List<RouteMenuDTO> buildFilteredSubtree(Long parentId, MenuFilterContext ctx, Set<Long> visited) {
        if (parentId == null || !visited.add(parentId)) {
            return Collections.emptyList();
        }
        List<SysMenu> candidates = ctx.childrenMap().get(parentId);
        if (CollectionUtils.isEmpty(candidates)) {
            return Collections.emptyList();
        }
        List<RouteMenuDTO> result = new ArrayList<>();
        for (SysMenu menu : candidates) {
            if (menu == null || menu.getId() == null || visited.contains(menu.getId())) {
                continue;
            }
            MenuTypeEnum nodeType = MenuTypeEnum.fromCode(menu.getMenuType());
            if (!ctx.isReachable(menu) || nodeType == null || nodeType == MenuTypeEnum.BUTTON) {
                continue;
            }
            List<RouteMenuDTO> children = buildFilteredSubtree(menu.getId(), ctx, visited);
            if (nodeType == MenuTypeEnum.DIRECTORY) {
                if (!children.isEmpty()) {
                    result.add(toRouteMenuDTO(menu, children));
                }
                continue;
            }
            if (nodeType == MenuTypeEnum.MENU && ctx.isMenuPermitted(menu.getId())) {
                result.add(toRouteMenuDTO(menu, children));
            }
        }
        return result.isEmpty() ? Collections.emptyList() : result;
    }

    private void collectReachablePermissions(
            Long parentId,
            MenuFilterContext ctx,
            List<String> collector,
            Set<Long> visited
    ) {
        if (parentId == null || !visited.add(parentId)) {
            return;
        }
        List<SysMenu> candidates = ctx.childrenMap().get(parentId);
        if (CollectionUtils.isEmpty(candidates)) {
            return;
        }
        for (SysMenu menu : candidates) {
            if (menu == null || menu.getId() == null || visited.contains(menu.getId())) {
                continue;
            }
            MenuTypeEnum nodeType = MenuTypeEnum.fromCode(menu.getMenuType());
            if (!ctx.isReachable(menu) || nodeType == null) {
                continue;
            }
            boolean inPackage = ctx.isInPackage(menu.getId());
            // 目录 M 在半选套餐模式（menu_check_strictly=0）下可未入套餐表但允许下探；页面 C 超出套餐则直接截断其子按钮 F
            if (nodeType != MenuTypeEnum.DIRECTORY && !inPackage) {
                continue;
            }
            if (inPackage && ctx.roleMenuIds().contains(menu.getId()) && StringUtils.hasText(menu.getPerms())) {
                collector.add(menu.getPerms().trim());
            }
            collectReachablePermissions(menu.getId(), ctx, collector, visited);
        }
    }

    private List<RouteMenuDTO> translateRouteMenus(List<RouteMenuDTO> routes) {
        if (CollectionUtils.isEmpty(routes) || !solidI18nTranslator.isEnabled()) {
            return routes;
        }
        Set<String> keys = new LinkedHashSet<>();
        collectRouteMenuTranslationKeys(routes, keys);
        if (keys.isEmpty()) {
            return routes;
        }
        Map<String, String> translations = solidI18nTranslator.translateBatch(keys);
        if (CollectionUtils.isEmpty(translations)) {
            return routes;
        }
        return copyRouteMenusWithTranslations(routes, translations);
    }

    private static void collectRouteMenuTranslationKeys(List<RouteMenuDTO> nodes, Set<String> keys) {
        for (RouteMenuDTO node : nodes) {
            if (node == null) {
                continue;
            }
            if (node.getId() != null) {
                keys.add(buildMenuTitleKey(node.getId()));
            }
            if (!CollectionUtils.isEmpty(node.getChildren())) {
                collectRouteMenuTranslationKeys(node.getChildren(), keys);
            }
        }
    }

    private static List<RouteMenuDTO> copyRouteMenusWithTranslations(
            List<RouteMenuDTO> nodes,
            Map<String, String> translations
    ) {
        List<RouteMenuDTO> copies = new ArrayList<>(nodes.size());
        for (RouteMenuDTO node : nodes) {
            if (node == null) {
                continue;
            }
            String translated = node.getId() != null ? translations.get(buildMenuTitleKey(node.getId())) : null;
            String effectiveTitle = StringUtils.hasText(translated) ? translated : node.getTitle();
            List<RouteMenuDTO> copiedChildren = CollectionUtils.isEmpty(node.getChildren())
                    ? Collections.emptyList()
                    : copyRouteMenusWithTranslations(node.getChildren(), translations);
            copies.add(RouteMenuDTO.builder()
                    .id(node.getId())
                    .parentId(node.getParentId())
                    .menuType(node.getMenuType())
                    .title(effectiveTitle)
                    .name(node.getName())
                    .path(node.getPath())
                    .component(node.getComponent())
                    .redirect(node.getRedirect())
                    .icon(node.getIcon())
                    .sort(node.getSort())
                    .visible(node.getVisible())
                    .keepAlive(node.getKeepAlive())
                    .isExternal(node.getIsExternal())
                    .platformOnly(node.getPlatformOnly())
                    .children(copiedChildren)
                    .build());
        }
        return copies;
    }

    private static String buildMenuTitleKey(Long menuId) {
        return MENU_TITLE_KEY_PREFIX + menuId + MENU_TITLE_KEY_SUFFIX;
    }

    private static RouteMenuDTO toRouteMenuDTO(SysMenu menu, List<RouteMenuDTO> children) {
        return RouteMenuDTO.builder()
                .id(menu.getId())
                .parentId(menu.getParentId())
                .menuType(menu.getMenuType())
                .title(menu.getTitle())
                .name(menu.getName())
                .path(menu.getPath())
                .component(menu.getComponent())
                .redirect(menu.getRedirect())
                .icon(menu.getIcon())
                .sort(menu.getSort())
                .visible(menu.getVisible())
                .keepAlive(SystemContextSupport.toBooleanFlag(menu.getKeepAlive()))
                .isExternal(SystemContextSupport.toBooleanFlag(menu.getIsExternal()))
                .platformOnly(SystemContextSupport.toBooleanFlag(menu.getPlatformOnly()))
                .children(CollectionUtils.isEmpty(children) ? Collections.emptyList() : children)
                .build();
    }

    private record MenuFilterContext(
            Map<Long, List<SysMenu>> childrenMap,
            Set<Long> disabledHiddenMenuIds,
            Set<Long> roleMenuIds,
            Set<Long> packageMenuIds,
            boolean superAdmin,
            boolean platformView,
            boolean tenantEnabled
    ) {
        private boolean isReachable(SysMenu menu) {
            if (!CommonStatusEnum.NORMAL.getCode().equals(menu.getStatus())) {
                return false;
            }
            if (menu.getId() != null && disabledHiddenMenuIds.contains(menu.getId())) {
                return false;
            }
            if (!platformView && SystemContextSupport.isFlagTrue(menu.getPlatformOnly())) {
                return false;
            }
            return tenantEnabled || !MenuTreeSupport.isTenantGovernanceMenu(menu);
        }

        private boolean isInPackage(Long menuId) {
            return platformView || packageMenuIds.contains(menuId);
        }

        private boolean isMenuPermitted(Long menuId) {
            boolean authorized = superAdmin || roleMenuIds.contains(menuId);
            return authorized && isInPackage(menuId);
        }
    }
}
