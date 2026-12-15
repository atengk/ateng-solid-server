package io.github.atengk.solid.ext.workflow.request;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import lombok.Data;

import java.util.ArrayList;
import java.util.List;

/**
 * 退回至指定前置审批节点或发起节点请求参数。
 *
 * @author Ateng
 * @since 2026-12-15
 */
@Data
public class WorkflowReturnTaskRequest {

    /**
     * 目标退回节点标识（须在 {@code returnable-nodes} 许可列表内）
     */
    @NotBlank(message = "退回目标节点标识不能为空")
    @Size(max = 64, message = "目标节点标识长度不能超过 64 个字符")
    private String targetNodeId;

    /**
     * 退回意见或原因说明
     */
    @Size(max = 500, message = "退回意见长度不能超过 500 个字符")
    private String comment;

    /**
     * 退回时顺便抄送的同租户在职用户主键集合
     */
    private List<Long> ccUserIds = new ArrayList<>();
}
