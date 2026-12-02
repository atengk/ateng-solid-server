package io.github.atengk.solid.system.service.remote;

import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import io.github.atengk.boot.core.context.TenantContextHolder;
import io.github.atengk.solid.common.constant.SolidConstants;
import io.github.atengk.solid.common.enums.CommonStatusEnum;
import io.github.atengk.solid.common.spi.extension.ExtensionMenuMatcher;
import io.github.atengk.solid.common.spi.extension.SolidExtensionDescriptor;
import io.github.atengk.solid.system.api.dto.ExtensionDescriptorDTO;
import io.github.atengk.solid.system.api.dto.TenantAuthDTO;
import io.github.atengk.solid.system.api.enums.MenuTypeEnum;
import io.github.atengk.solid.system.api.service.RemoteExtensionService;
import io.github.atengk.solid.system.api.service.RemoteTenantService;
import io.github.atengk.solid.system.api.support.ExtensionDescriptorSupport;
import io.github.atengk.solid.system.entity.SysMenu;
import io.github.atengk.solid.system.entity.SysTenantPackage;
import io.github.atengk.solid.system.entity.SysTenantPackageMenu;
import io.github.atengk.solid.system.mapper.SysMenuMapper;
import io.github.atengk.solid.system.mapper.SysTenantPackageMapper;
import io.github.atengk.solid.system.mapper.SysTenantPackageMenuMapper;
import io.github.atengk.solid.system.support.MenuTreeSupport;
import io.github.atengk.solid.system.support.SystemContextSupport;
import lombok.RequiredArgsConstructor;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.stereotype.Service;
import org.springframework.util.CollectionUtils;

import java.time.LocalDateTime;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * 系统管理域可插拔扩展收集与租户套餐授权裁决远程服务实现。
 *
 * @author Ateng
 * @since 2026-12-03
 */
@Service
@RequiredArgsConstructor
public class RemoteExtensionServiceImpl implements RemoteExtensionService {

    private final ObjectProvider<SolidExtensionDescriptor> extensionDescriptorsProvider;
    private final RemoteTenantService remoteTenantService;
    private final SysTenantPackageMapper sysTenantPackageMapper;
    private final SysTenantPackageMenuMapper sysTenantPackageMenuMapper;
    private final SysMenuMapper sysMenuMapper;

    @Override
    public List<ExtensionDescriptorDTO> listSystemExtensions() {
        return ExtensionDescriptorSupport.toDescriptorList(extensionDescriptorsProvider);
    }

    @Override
    public List<String> resolveTenantGrantedExtensions(Long ownerTenantId, List<String> candidateExtensionIds) {
        if (ownerTenantId == null || CollectionUtils.isEmpty(candidateExtensionIds)) {
            return Collections.emptyList();
        }
        List<String> normalizedCandidates = ExtensionDescriptorSupport.normalizeExtensionIds(candidateExtensionIds);
        if (normalizedCandidates.isEmpty()) {
            return Collections.emptyList();
        }
        if (SolidConstants.PLATFORM_TENANT_ID.equals(ownerTenantId)) {
            return normalizedCandidates;
        }

        // 1. 校验归属租户存在、处于正常有效期内且已绑定套餐
        TenantAuthDTO tenant = remoteTenantService.getTenantById(ownerTenantId);
        if (tenant == null || !tenant.isAvailableAt(LocalDateTime.now()) || tenant.getPackageId() == null) {
            return Collections.emptyList();
        }

        // 2. 在平台共享表视角下按菜单树可达性剪枝后，批量提取归属套餐命中的扩展集合
        Set<String> grantedExtensions = TenantContextHolder.runWithoutTenant(
                () -> loadGrantedExtensionsFromPackage(tenant.getPackageId())
        );
        if (grantedExtensions.isEmpty()) {
            return Collections.emptyList();
        }
        List<String> matched = normalizedCandidates.stream()
                .filter(grantedExtensions::contains)
                .toList();
        return matched.isEmpty() ? Collections.emptyList() : matched;
    }

    private Set<String> loadGrantedExtensionsFromPackage(Long packageId) {
        SysTenantPackage pkg = sysTenantPackageMapper.selectById(packageId);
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
        Set<Long> packageMenuIds = new HashSet<>(packageMenus.size());
        for (SysTenantPackageMenu pm : packageMenus) {
            if (pm.getMenuId() != null) {
                packageMenuIds.add(pm.getMenuId());
            }
        }
        if (packageMenuIds.isEmpty()) {
            return Collections.emptySet();
        }
        List<SysMenu> allMenus = sysMenuMapper.selectList(
                Wrappers.<SysMenu>lambdaQuery()
                        .select(
                                SysMenu::getId,
                                SysMenu::getParentId,
                                SysMenu::getMenuType,
                                SysMenu::getStatus,
                                SysMenu::getPlatformOnly,
                                SysMenu::getPath,
                                SysMenu::getComponent,
                                SysMenu::getPerms
                        )
        );
        if (CollectionUtils.isEmpty(allMenus)) {
            return Collections.emptySet();
        }
        Map<Long, List<SysMenu>> childrenMap = MenuTreeSupport.groupByParentId(allMenus);
        Set<String> granted = new HashSet<>();
        collectGrantedExtensions(0L, childrenMap, packageMenuIds, granted, new HashSet<>());
        return granted.isEmpty() ? Collections.emptySet() : granted;
    }

    private boolean collectGrantedExtensions(
            Long parentId,
            Map<Long, List<SysMenu>> childrenMap,
            Set<Long> packageMenuIds,
            Set<String> granted,
            Set<Long> visited
    ) {
        if (parentId == null || !visited.add(parentId)) {
            return false;
        }
        List<SysMenu> candidates = childrenMap.get(parentId);
        if (CollectionUtils.isEmpty(candidates)) {
            return false;
        }
        boolean hasGrantedInSubtree = false;
        for (SysMenu menu : candidates) {
            if (menu == null || menu.getId() == null || visited.contains(menu.getId())) {
                continue;
            }
            MenuTypeEnum nodeType = MenuTypeEnum.fromCode(menu.getMenuType());
            if (!isMenuReachableForTenant(menu) || nodeType == null) {
                continue;
            }
            boolean inPackage = packageMenuIds.contains(menu.getId());
            if (nodeType == MenuTypeEnum.DIRECTORY) {
                // 目录 M 在半选套餐模式（menu_check_strictly=0）下可未直接入套餐表，仅当子孙存在有效授权限时放行并剔除空目录
                boolean childGranted = collectGrantedExtensions(menu.getId(), childrenMap, packageMenuIds, granted, visited);
                if (childGranted) {
                    hasGrantedInSubtree = true;
                    if (inPackage) {
                        granted.addAll(ExtensionMenuMatcher.extractExtensionIds(
                                menu.getPath(), menu.getComponent(), menu.getPerms()
                        ));
                    }
                }
                continue;
            }
            if (!inPackage) {
                continue;
            }
            hasGrantedInSubtree = true;
            granted.addAll(ExtensionMenuMatcher.extractExtensionIds(
                    menu.getPath(), menu.getComponent(), menu.getPerms()
            ));
            collectGrantedExtensions(menu.getId(), childrenMap, packageMenuIds, granted, visited);
        }
        return hasGrantedInSubtree;
    }

    private static boolean isMenuReachableForTenant(SysMenu menu) {
        return CommonStatusEnum.NORMAL.getCode().equals(menu.getStatus())
                && !SystemContextSupport.isFlagTrue(menu.getPlatformOnly());
    }
}
