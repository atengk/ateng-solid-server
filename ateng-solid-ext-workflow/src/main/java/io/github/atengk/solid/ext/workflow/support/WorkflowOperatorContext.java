package io.github.atengk.solid.ext.workflow.support;

import java.util.Objects;

/**
 * 审批工作流服务端操作人与工作租户标准化不可变上下文（由控制器层收口解析并向服务层传递）。
 *
 * @param effectiveTenantId 当前生效工作租户主键
 * @param ownerTenantId     登录账号自身归属租户主键（平台超管跨租户观察态下为 {@code 0L}）
 * @param userId            当前登录用户主键
 * @param username          当前登录用户展示账号或用户名
 * @param superAdmin        是否具备平台超级管理员角色
 * @param canDefinition     是否具备流程定义管理权限（{@code ext:workflow:definition}）
 * @param canPublish        是否具备流程发布启停权限（{@code ext:workflow:publish}）
 * @param canStart          是否具备流程发起权限（{@code ext:workflow:start}）
 * @param canApprove        是否具备流程审批与抄送收件权限（{@code ext:workflow:approve}）
 * @param canMonitor        是否具备全租户实例监控权限（{@code ext:workflow:monitor}）
 * @param canIntervene      是否具备管理员强制改派与终止权限（{@code ext:workflow:intervene}）
 * @author Ateng
 * @since 2026-12-15
 */
public record WorkflowOperatorContext(
        Long effectiveTenantId,
        Long ownerTenantId,
        Long userId,
        String username,
        boolean superAdmin,
        boolean canDefinition,
        boolean canPublish,
        boolean canStart,
        boolean canApprove,
        boolean canMonitor,
        boolean canIntervene
) {

    /**
     * 判断当前是否处于平台超管跨租户观察态（账号归属租户 {@code 0} 且操作工作租户非 {@code 0}）。
     *
     * @return true 表示处于跨租户观察态
     */
    public boolean isCrossTenantObservation() {
        return WorkflowContextSupport.isCrossTenantObservation(ownerTenantId, effectiveTenantId);
    }

    /**
     * 校验非跨租户观察态（用于发起申请、重提、撤回、办理待办、人工抄送与上传草稿附件等个人业务写操作）。
     */
    public void assertNotObservationForPersonalAction() {
        WorkflowContextSupport.assertNotObservationForPersonalAction(ownerTenantId, effectiveTenantId);
    }

    /**
     * 返回字符串形态的当前生效工作租户主键。
     *
     * @return 租户主键字符串
     */
    public String effectiveTenantIdStr() {
        return String.valueOf(Objects.requireNonNull(effectiveTenantId, "effectiveTenantId"));
    }

    /**
     * 返回字符串形态的当前操作人用户主键。
     *
     * @return 用户主键字符串
     */
    public String userIdStr() {
        return String.valueOf(Objects.requireNonNull(userId, "userId"));
    }
}
