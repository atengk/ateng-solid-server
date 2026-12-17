package io.github.atengk.solid.ext.i18n.support;

import io.github.atengk.solid.common.constant.SolidConstants;

/**
 * 多语言管理端操作人与工作租户上下文（与 Servlet 及 Sa-Token 解耦）。
 *
 * @param effectiveTenantId 当前生效工作租户主键（支持超管跨租户观察态切换）
 * @param ownerTenantId     登录账号归属租户主键
 * @param userId            当前登录用户主键
 * @param username          当前登录账号名
 * @param superAdmin        是否具备平台超级管理员角色
 *
 * @author Ateng
 * @since 2026-12-17
 */
public record I18nOperatorContext(
        Long effectiveTenantId,
        Long ownerTenantId,
        Long userId,
        String username,
        boolean superAdmin
) {

    /**
     * 判断当前操作者是否处于平台默认租户且非跨租户观察态（全球语种与平台基线词条写权限前置条件）。
     *
     * @return 若 {@code ownerTenantId == 0 && effectiveTenantId == 0} 返回 {@code true}
     */
    public boolean isPlatformNonObserving() {
        return SolidConstants.PLATFORM_TENANT_ID.equals(ownerTenantId)
                && SolidConstants.PLATFORM_TENANT_ID.equals(effectiveTenantId);
    }
}
