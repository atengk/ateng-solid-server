package io.github.atengk.solid.ext.workflow.request;

import jakarta.validation.constraints.Size;
import lombok.Data;

import java.util.ArrayList;
import java.util.List;

/**
 * 驳回终止流程审批待办请求参数。
 *
 * @author Ateng
 * @since 2026-12-15
 */
@Data
public class WorkflowRejectTaskRequest {

    /**
     * 驳回原因说明
     */
    @Size(max = 500, message = "驳回原因长度不能超过 500 个字符")
    private String comment;

    /**
     * 驳回时附带抄送的同租户在职用户主键集合
     */
    private List<Long> ccUserIds = new ArrayList<>();
}
