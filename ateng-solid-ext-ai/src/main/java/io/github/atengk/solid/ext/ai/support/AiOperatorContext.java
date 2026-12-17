package io.github.atengk.solid.ext.ai.support;

import io.github.atengk.solid.common.constant.SolidConstants;

import java.io.Serial;
import java.io.Serializable;

/**
 * 控制器解析并传入服务层的 AI 中心操作人身份与工作租户上下文（零 Web/Servlet 耦合）。
 *
 * @param workTenantId  当前操作生效的工作租户主键（超管观察态切换后为目标租户，否则同归属租户）
 * @param ownerTenantId 登录用户自身归属租户主键
 * @param userId        当前登录用户主键
 * @param username      当前登录账号名称快照
 * @param nickname      当前登录用户显示昵称快照
 * @param superAdmin    是否平台超级管理员角色
 * @author Ateng
 * @since 2026-12-17
 */
public record AiOperatorContext(
        Long workTenantId,
        Long ownerTenantId,
        Long userId,
        String username,
        String nickname,
        boolean superAdmin
) implements Serializable {

    @Serial
    private static final long serialVersionUID = 1L;

    /**
     * 判定当前操作人是否处于平台默认零租户且非观察态（仅此状态允许管理或设置 {@code platform_shared = 1}）。
     *
     * @return 若归属租户与当前工作租户均为 {@code 0L} 返回 {@code true}
     */
    public boolean isPlatformNonObserving() {
        return SolidConstants.PLATFORM_TENANT_ID.equals(ownerTenantId)
                && SolidConstants.PLATFORM_TENANT_ID.equals(workTenantId);
    }

    /**
     * 判定当前操作人是否处于跨租户观察态。
     *
     * @return 若工作租户与自身归属租户不一致返回 {@code true}
     */
    public boolean isObserving() {
        return workTenantId != null && !workTenantId.equals(ownerTenantId);
    }
}
