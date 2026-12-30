package io.github.atengk.solid.ext.workflow.vo;

import com.fasterxml.jackson.databind.annotation.JsonSerialize;
import com.fasterxml.jackson.databind.ser.std.ToStringSerializer;
import io.github.atengk.boot.workflow.enums.SignType;
import io.github.atengk.boot.workflow.enums.WorkflowTaskStatus;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.time.LocalDateTime;

/**
 * 审批待办与已办任务列表行视图对象。
 *
 * @author Ateng
 * @since 2026-12-15
 */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class WorkflowTaskVO {

    /**
     * 任务主键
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
     * 关联执行令牌主键
     */
    @JsonSerialize(using = ToStringSerializer.class)
    private Long tokenId;

    /**
     * 流程编码
     */
    private String processKey;

    /**
     * 流程实例标题
     */
    private String title;

    /**
     * 发起人用户标识
     */
    private String starterId;

    /**
     * 发起人显示名称
     */
    private String starterName;

    /**
     * 任务所属节点标识
     */
    private String nodeId;

    /**
     * 任务所属节点名称
     */
    private String nodeName;

    /**
     * 当前受派人用户标识
     */
    private String assigneeId;

    /**
     * 受派人显示名称（已删/停用降级为 {@code #<userId>}）
     */
    private String assigneeName;

    /**
     * 受派人在当前工作租户是否已停用或删除（供监控视图醒目提示管理员改派）
     */
    private boolean assigneeInactive;

    /**
     * 当前待办是否允许无表单快捷批量同意（仅 {@code PENDING} 且当前节点无生效必填字段时为 {@code true}）
     */
    private boolean quickApproveAllowed;

    /**
     * 节点会签模式（SINGLE / OR_SIGN / AND_SIGN）
     */
    private SignType signType;

    /**
     * 任务状态（PENDING / APPROVED / REJECTED / RETURNED / CANCELLED）
     */
    private WorkflowTaskStatus status;

    /**
     * 任务状态中文标签
     */
    private String statusLabel;

    /**
     * 办理意见或备注
     */
    private String comment;

    /**
     * 任务截止时间
     */
    private LocalDateTime dueTime;

    /**
     * 任务办结时间
     */
    private LocalDateTime finishTime;

    /**
     * 创建时间
     */
    private LocalDateTime createTime;
}
