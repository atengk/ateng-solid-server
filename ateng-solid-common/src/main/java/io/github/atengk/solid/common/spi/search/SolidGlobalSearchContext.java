package io.github.atengk.solid.common.spi.search;

import java.io.Serial;
import java.io.Serializable;
import java.util.Collections;
import java.util.LinkedHashSet;
import java.util.Set;

/**
 * 跨扩展全局聚合检索的不可变调用上下文，用于各 {@link SolidGlobalSearchProvider} 判定自身对当前用户的可用性。
 *
 * @param ownerTenantId     调用人归属租户主键（个人侧检索严格以此租户隔离，严禁受跨租户观察态污染）
 * @param effectiveTenantId 当前请求生效工作租户主键（仅供按需参考）
 * @param userId            调用人用户主键
 * @param permissions       调用人实时权限码集合（不可变去重集合）
 * @param enabledExtensions 调用人归属租户当前已启用的扩展标识集合（不可变去重集合）
 * @author Ateng
 * @since 2026-12-30
 */
public record SolidGlobalSearchContext(
        Long ownerTenantId,
        Long effectiveTenantId,
        Long userId,
        Set<String> permissions,
        Set<String> enabledExtensions
) implements Serializable {

    @Serial
    private static final long serialVersionUID = 1L;

    private static final String ALL_PERMISSION_WILDCARD = "*:*:*";

    public SolidGlobalSearchContext {
        permissions = toImmutableSet(permissions);
        enabledExtensions = toImmutableSet(enabledExtensions);
    }

    /**
     * 判定调用人是否具备指定权限码（自动兼容超级管理员全权限通配符 {@code *:*} / {@code *:*:*}）。
     *
     * @param permission 目标权限码
     * @return 具备该权限返回 {@code true}
     */
    public boolean hasPermission(String permission) {
        if (permission == null || permission.isBlank() || permissions.isEmpty()) {
            return false;
        }
        return permissions.contains(ALL_PERMISSION_WILDCARD) || permissions.contains(permission.trim());
    }

    /**
     * 判定调用人归属租户是否已启用指定扩展标识。
     *
     * @param extensionId 扩展标识（如 {@code notice}、{@code workflow}、{@code file}、{@code document}）
     * @return 已启用返回 {@code true}
     */
    public boolean hasExtension(String extensionId) {
        if (extensionId == null || extensionId.isBlank() || enabledExtensions.isEmpty()) {
            return false;
        }
        return enabledExtensions.contains(extensionId.trim());
    }

    static Set<String> toImmutableSet(Set<String> source) {
        if (source == null || source.isEmpty()) {
            return Collections.emptySet();
        }
        LinkedHashSet<String> cleaned = new LinkedHashSet<>(source.size());
        for (String item : source) {
            if (item != null) {
                String trimmed = item.trim();
                if (!trimmed.isEmpty()) {
                    cleaned.add(trimmed);
                }
            }
        }
        return cleaned.isEmpty() ? Collections.emptySet() : Collections.unmodifiableSet(cleaned);
    }
}
