package io.github.atengk.solid.ext.workflow.api.event;

import io.github.atengk.solid.common.event.DomainEvent;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.io.Serial;
import java.time.LocalDateTime;
import java.util.UUID;

/**
 * 审批流程实例状态变更领域事件，在审批事务成功提交后（{@code afterCommit}）派发，
 * 供下游业务域基于 {@code bizType} + {@code bizKey} 幂等同步业务单据审批态。
 *
 * @author Ateng
 * @since 2026-12-15
 */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class WorkflowStatusChangedEvent implements DomainEvent {

    @Serial
    private static final long serialVersionUID = 1L;

    /**
     * 事件全局唯一标识
     */
    @Builder.Default
    private String eventId = UUID.randomUUID().toString();

    /**
     * 事件触发时间
     */
    @Builder.Default
    private LocalDateTime occurredAt = LocalDateTime.now();

    /**
     * 实例所属工作租户主键（非空）
     */
    private Long tenantId;

    /**
     * 全链路追踪标识
     */
    private String traceId;

    /**
     * 流程实例主键
     */
    private Long instanceId;

    /**
     * 流程定义编码
     */
    private String processKey;

    /**
     * 流程定义发布版本号
     */
    private Integer versionNo;

    /**
     * 关联业务单据类型标识（可空）
     */
    private String bizType;

    /**
     * 关联业务单据唯一键（可空）
     */
    private String bizKey;

    /**
     * 变更前状态编码（首次发起场景可能为 {@code null}）
     */
    private String previousStatus;

    /**
     * 变更后当前状态编码
     */
    private String currentStatus;

    /**
     * 本次触发状态跃迁的操作人用户主键
     */
    private Long operatorUserId;
}
