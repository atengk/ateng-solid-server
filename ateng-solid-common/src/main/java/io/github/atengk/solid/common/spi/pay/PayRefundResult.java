package io.github.atengk.solid.common.spi.pay;

import java.io.Serial;
import java.io.Serializable;
import java.math.BigDecimal;
import java.time.LocalDateTime;

/**
 * 退款申请或退款单查询结果。
 *
 * @param available       支付扩展是否可用
 * @param refundNo        平台全局唯一退款单号
 * @param payOrderNo      关联的平台支付单号
 * @param status          退款单生命周期状态
 * @param refundAmount    本次退款金额（元）
 * @param channelRefundNo 渠道退款流水号
 * @param failReason      退款失败原因摘要（非失败态为 {@code null}）
 * @param refundTime      渠道确认退款成功时间
 * @author Ateng
 * @since 2026-12-17
 */
public record PayRefundResult(
        boolean available,
        String refundNo,
        String payOrderNo,
        PayRefundState status,
        BigDecimal refundAmount,
        String channelRefundNo,
        String failReason,
        LocalDateTime refundTime
) implements Serializable {

    @Serial
    private static final long serialVersionUID = 1L;

    /**
     * 构造扩展不可用时的占位返回结果。
     *
     * @return {@code available = false} 的空结果
     */
    public static PayRefundResult unavailable() {
        return new PayRefundResult(false, null, null, null, null, null, null, null);
    }
}
