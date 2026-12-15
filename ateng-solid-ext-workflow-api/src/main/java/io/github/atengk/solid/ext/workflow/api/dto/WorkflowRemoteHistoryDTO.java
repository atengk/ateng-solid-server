package io.github.atengk.solid.ext.workflow.api.dto;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.io.Serial;
import java.io.Serializable;
import java.time.LocalDateTime;

/**
 * 面向外部业务模块导出的审批流转历史只读视图契约。
 *
 * @author Ateng
 * @since 2026-12-15
 */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class WorkflowRemoteHistoryDTO implements Serializable {

    @Serial
    private static final long serialVersionUID = 1L;

    /**
     * 审批历史主键
     */
    private Long id;

    /**
     * 所属工作租户主键
     */
    private Long tenantId;

    /**
     * 所属流程实例主键
     */
    private Long instanceId;

    /**
     * 关联审批任务主键（系统动作可能为空）
     */
    private Long taskId;

    /**
     * 流程节点标识
     */
    private String nodeId;

    /**
     * 流程节点名称
     */
    private String nodeName;

    /**
     * 审批动作编码（如 SUBMIT / APPROVE / REJECT / RETURN / TRANSFER / WITHDRAW / TERMINATE 等）
     */
    private String actionType;

    /**
     * 执行动作的操作人用户主键
     */
    private Long operatorUserId;

    /**
     * 目标处理人或被抄送人用户主键（转办/改派/抄送时有值）
     */
    private Long targetUserId;

    /**
     * 目标退回节点标识（退回时有值）
     */
    private String targetNodeId;

    /**
     * 审批意见或干预原因说明
     */
    private String comment;

    /**
     * 动作发生时间
     */
    private LocalDateTime operateTime;
}
