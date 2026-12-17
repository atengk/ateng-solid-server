package io.github.atengk.solid.common.spi.pay;

import io.github.atengk.solid.common.event.DomainEvent;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.io.Serial;
import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.UUID;

/**
 * 退款单确认退款成功后在事务提交阶段发布的跨模块领域事件。
 *
 * @author Ateng
 * @since 2026-12-17
 */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class PayRefundedEvent implements DomainEvent {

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
     * 平台全局唯一退款单号
     */
    private String refundNo;

    /**
     * 关联的平台支付单号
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
     * 本次退款金额（元）
     */
    private BigDecimal refundAmount;

    /**
     * 订单累计成功退款总金额（元）
     */
    private BigDecimal totalRefundedAmount;

    /**
     * 订单正交退款聚合状态（{@code PARTIAL} 或 {@code FULL}）
     */
    private PayOrderRefundState orderRefundStatus;

    /**
     * 渠道确认退款成功时间
     */
    private LocalDateTime refundTime;
}
