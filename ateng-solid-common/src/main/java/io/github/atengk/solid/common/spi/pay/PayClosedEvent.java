package io.github.atengk.solid.common.spi.pay;

import io.github.atengk.solid.common.event.DomainEvent;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.io.Serial;
import java.time.LocalDateTime;
import java.util.UUID;

/**
 * 支付订单主动关闭或超时自动关闭后在事务提交阶段发布的跨模块领域事件。
 *
 * @author Ateng
 * @since 2026-12-17
 */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class PayClosedEvent implements DomainEvent {

    @Serial
    private static final long serialVersionUID = 1L;

    /**
     * 事件全局唯一标识（用于消费端幂等去重）
     */
    @Builder.Default
    private String eventId = UUID.randomUUID().toString();

    /**
     * 事件发生时间戳
     */
    @Builder.Default
    private LocalDateTime occurredAt = LocalDateTime.now();

    /**
     * 所属租户主键
     */
    private Long tenantId;

    /**
     * 全链路追踪标识
     */
    private String traceId;

    /**
     * 平台全局唯一支付单号
     */
    private String payOrderNo;

    /**
     * 上游业务域标签
     */
    private String bizType;

    /**
     * 上游业务单据号
     */
    private String bizOrderNo;

    /**
     * 关闭终态（{@code CLOSED} 或 {@code EXPIRED}）
     */
    private PayOrderState closeStatus;

    /**
     * 关单或过期关闭时间
     */
    private LocalDateTime closeTime;
}
