package io.github.atengk.solid.ext.workflow.vo;

import com.fasterxml.jackson.databind.annotation.JsonSerialize;
import com.fasterxml.jackson.databind.ser.std.ToStringSerializer;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

/**
 * 快捷批量同意结果中的单条任务执行明细。
 *
 * @author Ateng
 * @since 2026-12-30
 */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class WorkflowBatchApproveItemVO {

    /**
     * 待办任务主键
     */
    @JsonSerialize(using = ToStringSerializer.class)
    private Long taskId;

    /**
     * 所属流程实例主键（若任务不存在则为空）
     */
    @JsonSerialize(using = ToStringSerializer.class)
    private Long instanceId;

    /**
     * 该条任务是否审批通过
     */
    private boolean success;

    /**
     * 该条执行状态码（成功固定为 {@code 200}，失败为对应业务错误码如 {@code 120026}）
     */
    private Integer code;

    /**
     * 该条执行结果说明
     */
    private String message;

    /**
     * 审批成功后更新的流程实例状态编码（失败时为空）
     */
    private String instanceStatus;
}
