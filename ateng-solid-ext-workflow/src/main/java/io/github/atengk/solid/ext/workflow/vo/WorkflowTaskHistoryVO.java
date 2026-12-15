package io.github.atengk.solid.ext.workflow.vo;

import com.fasterxml.jackson.databind.annotation.JsonSerialize;
import com.fasterxml.jackson.databind.ser.std.ToStringSerializer;
import io.github.atengk.boot.workflow.enums.WorkflowActionType;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.time.LocalDateTime;

/**
 * 流程实例全链路不可变审批流转记录视图对象。
 *
 * @author Ateng
 * @since 2026-12-15
 */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class WorkflowTaskHistoryVO {

    /**
     * 流水记录主键
     */
    @JsonSerialize(using = ToStringSerializer.class)
    private Long id;

    /**
     * 所属工作租户主键
     */
    @JsonSerialize(using = ToStringSerializer.class)
    private Long tenantId;

    /**
     * 所属流程实例主键
     */
    @JsonSerialize(using = ToStringSerializer.class)
    private Long instanceId;

    /**
     * 关联任务主键（发起或强终等动作可空）
     */
    @JsonSerialize(using = ToStringSerializer.class)
    private Long taskId;

    /**
     * 节点标识
     */
    private String nodeId;

    /**
     * 节点名称
     */
    private String nodeName;

    /**
     * 审批动作类型
     */
    private WorkflowActionType actionType;

    /**
     * 审批动作中文标签
     */
    private String actionLabel;

    /**
     * 操作人用户标识
     */
    private String operatorId;

    /**
     * 操作人展示姓名
     */
    private String operatorName;

    /**
     * 目标用户标识（转办或强制改派场景）
     */
    private String targetUserId;

    /**
     * 目标用户展示姓名
     */
    private String targetUserName;

    /**
     * 目标退回节点标识
     */
    private String targetNodeId;

    /**
     * 审批意见或理由说明
     */
    private String comment;

    /**
     * 操作发生时间
     */
    private LocalDateTime operateTime;
}
