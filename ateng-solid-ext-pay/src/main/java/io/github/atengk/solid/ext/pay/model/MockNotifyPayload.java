package io.github.atengk.solid.ext.pay.model;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.io.Serial;
import java.io.Serializable;
import java.math.BigDecimal;

/**
 * {@code MOCK} 模拟支付通道异步通知载荷 JSON 模型。
 *
 * @author Ateng
 * @since 2026-12-17
 */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class MockNotifyPayload implements Serializable {

    @Serial
    private static final long serialVersionUID = 1L;

    /**
     * 事件类型：{@code PAYMENT} / {@code REFUND} / {@code ORDER_CLOSED}
     */
    private String eventType;

    /**
     * 平台支付单号
     */
    private String payOrderNo;

    /**
     * 平台退款单号（退款通知必填）
     */
    private String refundNo;

    /**
     * 模拟渠道交易流水号
     */
    private String channelTradeNo;

    /**
     * 模拟渠道退款流水号
     */
    private String channelRefundNo;

    /**
     * 支付金额或退款金额（元）
     */
    private BigDecimal amount;

    /**
     * 付款方脱敏标识
     */
    private String payerIdentity;

    /**
     * 退款入账账户描述
     */
    private String userReceivedAccount;

    /**
     * 关单原因
     */
    private String closeReason;

    /**
     * 退款失败原因
     */
    private String failReason;

    /**
     * 退款状态：{@code SUCCESS} / {@code FAILED}（默认 {@code SUCCESS}）
     */
    private String refundStatus;

    /**
     * 事件发生时间（ISO-8601 或 {@code yyyy-MM-dd HH:mm:ss}，可空）
     */
    private String occurredTime;
}
