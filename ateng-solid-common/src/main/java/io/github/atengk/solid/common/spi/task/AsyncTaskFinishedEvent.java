package io.github.atengk.solid.common.spi.task;

import io.github.atengk.solid.common.event.DomainEvent;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.io.Serial;
import java.time.LocalDateTime;
import java.util.UUID;

/**
 * 异步任务进入终态后发布的跨模块领域事件（供订阅方零耦合扩展通知或统计）。
 *
 * @author Ateng
 * @since 2026-12-15
 */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class AsyncTaskFinishedEvent implements DomainEvent {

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
     * 任务所属工作租户主键
     */
    private Long tenantId;

    /**
     * 提交操作人归属租户主键（用于平台超管跨租户观察态发起任务后的个人侧站内信回流；历史发布方未填时为空）
     */
    private Long operatorOwnerTenantId;

    /**
     * 全链路追踪标识
     */
    private String traceId;

    /**
     * 任务台账主键
     */
    private Long taskId;

    /**
     * 提交操作人用户主键
     */
    private Long operatorUserId;

    /**
     * 任务处理器编码
     */
    private String taskCode;

    /**
     * 任务展示名称
     */
    private String taskName;

    /**
     * 任务类型
     */
    private AsyncTaskType taskType;

    /**
     * 最终执行终态
     */
    private AsyncTaskStatus finalStatus;

    /**
     * 总数据条数
     */
    private long totalCount;

    /**
     * 成功条数
     */
    private long successCount;

    /**
     * 失败条数
     */
    private long failCount;

    /**
     * 是否存在可供下载的产物文件
     */
    private boolean hasArtifact;

    /**
     * 终态脱敏错误摘要（成功时为空）
     */
    private String errorMessage;

    /**
     * 任务进入终态时间戳
     */
    private LocalDateTime finishedAt;

    /**
     * 解析个人侧回流（如站内信通知）应当使用的有效归属租户主键。
     * <p>
     * 优先使用 {@link #operatorOwnerTenantId}；当历史发布方未填充该字段时向后兼容回退至 {@link #tenantId}。
     * </p>
     *
     * @return 有效归属租户主键
     */
    public Long resolveEffectiveOwnerTenantId() {
        return operatorOwnerTenantId != null ? operatorOwnerTenantId : tenantId;
    }
}
