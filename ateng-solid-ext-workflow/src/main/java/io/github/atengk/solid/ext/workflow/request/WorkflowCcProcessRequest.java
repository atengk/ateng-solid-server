package io.github.atengk.solid.ext.workflow.request;

import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.Size;
import lombok.Data;

import java.util.ArrayList;
import java.util.List;

/**
 * 审批流人工抄送请求参数。
 *
 * @author Ateng
 * @since 2026-12-15
 */
@Data
public class WorkflowCcProcessRequest {

    /**
     * 关联待办任务主键（可选，用于在节点策略开启时校验 {@code allowCc}）
     */
    private Long taskId;

    /**
     * 抄送接收人用户主键列表（须均在当前租户启用在职）
     */
    @NotEmpty(message = "抄送接收人列表不能为空")
    private List<Long> receiverIds = new ArrayList<>();

    /**
     * 抄送附言
     */
    @Size(max = 500, message = "抄送附言长度不能超过 500 个字符")
    private String comment;
}
