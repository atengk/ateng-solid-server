package io.github.atengk.solid.ext.workflow.request;

import jakarta.validation.constraints.Size;
import lombok.Data;

/**
 * 发起人撤回流程实例请求参数。
 *
 * @author Ateng
 * @since 2026-12-15
 */
@Data
public class WorkflowInstanceWithdrawRequest {

    /**
     * 可选撤回说明
     */
    @Size(max = 500, message = "撤回说明长度不能超过 500 个字符")
    private String comment;
}
