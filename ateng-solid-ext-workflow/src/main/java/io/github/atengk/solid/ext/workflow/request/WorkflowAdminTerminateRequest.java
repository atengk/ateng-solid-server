package io.github.atengk.solid.ext.workflow.request;

import jakarta.validation.constraints.Size;
import lombok.Data;

/**
 * 管理员强制终止流程实例请求参数（原因说明在服务层严格校验并触发 {@code 120013}）。
 *
 * @author Ateng
 * @since 2026-12-15
 */
@Data
public class WorkflowAdminTerminateRequest {

    /**
     * 强制终止原因说明（必填）
     */
    @Size(max = 500, message = "终止原因说明长度不能超过 500 个字符")
    private String reason;
}
