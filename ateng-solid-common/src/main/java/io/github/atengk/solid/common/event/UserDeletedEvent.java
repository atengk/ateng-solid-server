package io.github.atengk.solid.common.event;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.io.Serial;
import java.time.LocalDateTime;
import java.util.Collections;
import java.util.List;
import java.util.UUID;

/**
 * 系统用户批量逻辑删除领域事件，由系统域在同一数据库删除事务内发布，
 * 供同库持久化的可插拔扩展同步清理关联的用户绑定或衍生记录。
 *
 * @author Ateng
 * @since 2026-12-08
 */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class UserDeletedEvent implements DomainEvent {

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
     * 被删除用户所属工作租户主键（非空）
     */
    private Long tenantId;

    /**
     * 全链路追踪标识
     */
    private String traceId;

    /**
     * 已逻辑删除的用户主键集合（非空且去重）
     */
    @Builder.Default
    private List<Long> userIds = Collections.emptyList();
}
