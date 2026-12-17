package io.github.atengk.solid.common.spi.pay;

import java.io.Serial;
import java.io.Serializable;
import java.math.BigDecimal;
import java.time.LocalDateTime;

/**
 * 支付订单详情查询结果。
 *
 * @param available      支付扩展是否可用
 * @param payOrderNo     平台全局唯一支付单号
 * @param bizType        上游业务域标签
 * @param bizOrderNo     上游业务单据号
 * @param channel        支付渠道类型
 * @param tradeScene     交易场景类型
 * @param merchantCode   逻辑商户编码
 * @param status         订单主生命周期状态
 * @param refundStatus   正交退款聚合状态
 * @param totalAmount    应付金额（元）
 * @param paidAmount     实付确认金额（元）
 * @param refundedAmount 累计成功已退款金额（元）
 * @param channelTradeNo 渠道交易流水号
 * @param attach         透传附加数据
 * @param payTime        渠道确认支付时间
 * @param expireTime     订单过期时间
 * @param closeTime      订单关闭或过期时间
 * @author Ateng
 * @since 2026-12-17
 */
public record PayOrderDetailResult(
        boolean available,
        String payOrderNo,
        String bizType,
        String bizOrderNo,
        PayChannelType channel,
        PayTradeScene tradeScene,
        String merchantCode,
        PayOrderState status,
        PayOrderRefundState refundStatus,
        BigDecimal totalAmount,
        BigDecimal paidAmount,
        BigDecimal refundedAmount,
        String channelTradeNo,
        String attach,
        LocalDateTime payTime,
        LocalDateTime expireTime,
        LocalDateTime closeTime
) implements Serializable {

    @Serial
    private static final long serialVersionUID = 1L;

    /**
     * 构造扩展不可用时的占位返回结果。
     *
     * @return {@code available = false} 的空结果
     */
    public static PayOrderDetailResult unavailable() {
        return new PayOrderDetailResult(false, null, null, null, null, null, null,
                null, null, null, null, null, null, null, null, null, null);
    }
}
