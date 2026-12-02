package io.github.atengk.solid.auth.service;

import io.github.atengk.solid.auth.vo.LoginConfigVO.LoginExtensionVO;
import io.github.atengk.solid.common.constant.SolidConstants;
import io.github.atengk.solid.system.api.dto.ExtensionDescriptorDTO;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.util.CollectionUtils;
import org.springframework.util.StringUtils;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/**
 * 认证域扩展能力聚合与边界裁决服务，统一收敛登录前最小公开能力与登录后归属租户套餐门禁过滤。
 *
 * @author Ateng
 * @since 2026-12-03
 */
@Service
@RequiredArgsConstructor
public class ExtensionCapabilityService {

    private final ExtensionCatalogProvider extensionCatalogProvider;

    /**
     * 获取允许在登录前匿名暴露的登录扩展元数据列表（严格屏蔽后台非登录扩展）。
     *
     * @return 登录前公开扩展视图列表；无可用项时返回空集合
     */
    public List<LoginExtensionVO> listBeforeLoginExtensions() {
        List<ExtensionDescriptorDTO> descriptors = extensionCatalogProvider.listBeforeLoginDescriptors();
        if (CollectionUtils.isEmpty(descriptors)) {
            return Collections.emptyList();
        }
        Map<String, LoginExtensionVO> collected = new LinkedHashMap<>(descriptors.size());
        for (ExtensionDescriptorDTO dto : descriptors) {
            if (dto == null || !dto.isExposeBeforeLogin() || !StringUtils.hasText(dto.getExtensionId())) {
                continue;
            }
            String extensionId = normalizeExtensionId(dto.getExtensionId());
            Map<String, Object> metadata = CollectionUtils.isEmpty(dto.getBeforeLoginMetadata())
                    ? Collections.emptyMap()
                    : Collections.unmodifiableMap(new LinkedHashMap<>(dto.getBeforeLoginMetadata()));
            collected.putIfAbsent(extensionId, LoginExtensionVO.builder()
                    .id(extensionId)
                    .metadata(metadata)
                    .build());
        }
        return collected.isEmpty() ? Collections.emptyList() : List.copyOf(collected.values());
    }

    /**
     * 计算指定登录账号归属租户视角下已启用的扩展标识列表（自动剔除仅单体前端项并校验多租户套餐权限）。
     *
     * @param ownerTenantId 登录账号归属租户主键（超管跨租户观察态仍传归属平台租户 {@code 0L}）
     * @param tenantEnabled 系统是否开启 SaaS 多租户模式
     * @return 已启用且获准访问的扩展标识列表；无启用项时保底返回空集合
     */
    public List<String> resolveEnabledExtensions(Long ownerTenantId, boolean tenantEnabled) {
        List<ExtensionDescriptorDTO> allDescriptors = extensionCatalogProvider.listAllDescriptors();
        if (CollectionUtils.isEmpty(allDescriptors)) {
            return Collections.emptyList();
        }
        boolean cloudMode = extensionCatalogProvider.isCloudMode();
        Map<String, ExtensionDescriptorDTO> visibleMap = new LinkedHashMap<>(allDescriptors.size());
        List<String> gatedIds = new ArrayList<>();
        for (ExtensionDescriptorDTO dto : allDescriptors) {
            if (dto == null || !StringUtils.hasText(dto.getExtensionId())) {
                continue;
            }
            if (cloudMode && dto.isMonolithOnlyForFrontend()) {
                continue;
            }
            String extensionId = normalizeExtensionId(dto.getExtensionId());
            if (visibleMap.putIfAbsent(extensionId, dto) == null && dto.isTenantPackageGated()) {
                gatedIds.add(extensionId);
            }
        }
        if (visibleMap.isEmpty()) {
            return Collections.emptyList();
        }

        // 1. 仅在开启多租户且登录人为非平台租户账号时，对受套餐门禁约束的扩展执行归属租户套餐裁决
        boolean requiresPackageCheck = tenantEnabled
                && !gatedIds.isEmpty()
                && !SolidConstants.PLATFORM_TENANT_ID.equals(ownerTenantId);
        Set<String> grantedGatedIds = Collections.emptySet();
        if (requiresPackageCheck && ownerTenantId != null) {
            List<String> granted = extensionCatalogProvider.resolveTenantGrantedExtensions(ownerTenantId, gatedIds);
            if (!CollectionUtils.isEmpty(granted)) {
                grantedGatedIds = new HashSet<>(granted.size());
                for (String item : granted) {
                    if (StringUtils.hasText(item)) {
                        grantedGatedIds.add(normalizeExtensionId(item));
                    }
                }
            }
        }

        // 2. 按原序汇总最终对当前登录用户可见的扩展标识
        List<String> result = new ArrayList<>(visibleMap.size());
        for (Map.Entry<String, ExtensionDescriptorDTO> entry : visibleMap.entrySet()) {
            String extensionId = entry.getKey();
            ExtensionDescriptorDTO dto = entry.getValue();
            if (!requiresPackageCheck || !dto.isTenantPackageGated() || grantedGatedIds.contains(extensionId)) {
                result.add(extensionId);
            }
        }
        return result.isEmpty() ? Collections.emptyList() : List.copyOf(result);
    }

    private static String normalizeExtensionId(String extensionId) {
        return extensionId.trim().toLowerCase(Locale.ROOT);
    }
}
