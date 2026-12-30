package io.github.atengk.solid.common.spi.search;

import java.io.Serial;
import java.io.Serializable;
import java.util.Set;

/**
 * 跨扩展全局聚合检索的不可变查询入参，单源夹逼单类返回条数上限（{@code 1..10}，默认 {@code 5}）。
 *
 * @param ownerTenantId     调用人归属租户主键（各提供者必须强锁定此租户隔离数据）
 * @param effectiveTenantId 当前请求生效工作租户主键
 * @param userId            调用人用户主键
 * @param permissions       调用人实时权限码不可变集合
 * @param keyword           已去首尾空白的检索关键词
 * @param limit             单类最大返回命中数（经构造器强制夹逼至 {@code 1..10}，非正值默认 {@code 5}）
 * @author Ateng
 * @since 2026-12-30
 */
public record SolidGlobalSearchQuery(
        Long ownerTenantId,
        Long effectiveTenantId,
        Long userId,
        Set<String> permissions,
        String keyword,
        int limit
) implements Serializable {

    @Serial
    private static final long serialVersionUID = 1L;

    /**
     * 单类默认返回命中条数
     */
    public static final int DEFAULT_LIMIT = 5;

    /**
     * 单类最小允许返回命中条数
     */
    public static final int MIN_LIMIT = 1;

    /**
     * 单类最大允许返回命中条数
     */
    public static final int MAX_LIMIT = 10;

    private static final String ALL_PERMISSION_WILDCARD = "*:*:*";

    public SolidGlobalSearchQuery {
        permissions = SolidGlobalSearchContext.toImmutableSet(permissions);
        keyword = keyword == null ? "" : keyword.trim();
        limit = clampLimit(limit);
    }

    /**
     * 便捷构造器：使用默认单类返回上限 {@link #DEFAULT_LIMIT}。
     *
     * @param ownerTenantId     调用人归属租户主键
     * @param effectiveTenantId 当前生效工作租户主键
     * @param userId            调用人用户主键
     * @param permissions       调用人实时权限码集合
     * @param keyword           检索关键词
     */
    public SolidGlobalSearchQuery(
            Long ownerTenantId,
            Long effectiveTenantId,
            Long userId,
            Set<String> permissions,
            String keyword
    ) {
        this(ownerTenantId, effectiveTenantId, userId, permissions, keyword, DEFAULT_LIMIT);
    }

    /**
     * 单源夹逼单类最大返回命中条数：空值或非正值回落 {@link #DEFAULT_LIMIT}，超出上限夹逼至 {@link #MAX_LIMIT}。
     *
     * @param rawLimit 原始条数入参（可为空）
     * @return 落在 {@code [1, 10]} 区间内的安全条数
     */
    public static int clampLimit(Integer rawLimit) {
        if (rawLimit == null || rawLimit < MIN_LIMIT) {
            return DEFAULT_LIMIT;
        }
        return Math.min(rawLimit, MAX_LIMIT);
    }

    /**
     * 判定调用人是否具备指定权限码（自动兼容超级管理员全权限通配符 {@code *:*:*}）。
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
}
