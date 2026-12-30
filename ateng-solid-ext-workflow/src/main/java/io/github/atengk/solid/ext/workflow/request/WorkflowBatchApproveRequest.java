package io.github.atengk.solid.ext.workflow.request;

import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.Size;
import lombok.Data;

import java.util.List;

/**
 * 待办任务快捷批量同意请求体（仅适用于当前节点不含生效必填表单字段的待办，单次上限 20 条）。
 *
 * @author Ateng
 * @since 2026-12-30
 */
@Data
public class WorkflowBatchApproveRequest {

    /**
     * 待批量同意的待办任务主键列表（去重后单次最多 20 条）
     */
    @NotEmpty(message = "待批量同意的任务主键列表不能为空")
    private List<Long> taskIds;

    /**
     * 可选统一审批意见（最长 500 字符）
     */
    @Size(max = 500, message = "审批意见不能超过 500 个字符")
    private String comment;
}
