package io.github.atengk.solid.ext.workflow.request;

import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import lombok.Data;

/**
 * 管理员强制改派待办任务请求参数（原因说明在服务层严格校验并触发 {@code 120013}）。
 *
 * @author Ateng
 * @since 2026-12-15
 */
@Data
public class WorkflowAdminReassignRequest {

    /**
     * 新受派人用户主键（须为当前工作租户在职有效用户）
     */
    @NotNull(message = "目标受派人用户主键不能为空")
    private Long targetUserId;

    /**
     * 强制改派原因说明（必填）
     */
    @Size(max = 500, message = "改派原因说明长度不能超过 500 个字符")
    private String reason;
}
