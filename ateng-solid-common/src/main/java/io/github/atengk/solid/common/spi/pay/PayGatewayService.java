package io.github.atengk.solid.common.spi.pay;

import java.util.List;

/**
 * 面向核心域与远期多端（小程序/App/门户/业务域）开放的统一支付网关口 SPI。
 * <p>
 * 保持纯 Java 零支付底座与零持久层依赖；在 {@code ext-pay} 停用或被物理裁剪时，
 * 默认由 {@link NoopPayGatewayService} 安全兜底并返回不可用标识。
 * </p>
 *
 * @author Ateng
 * @since 2026-12-17
 */
public interface PayGatewayService {

    /**
     * 指示当前运行时是否已启用真实支付网关实现。
     *
     * @return {@code true} 表示可用，默认 {@code false}
     */
    default boolean isAvailable() {
        return false;
    }

    /**
     * 发起统一下单并生成前端调起凭据。
     *
     * @param command 统一下单指令
     * @return 下单结果与调起凭据；扩展不可用时返回 {@link PayUnifiedOrderResult#unavailable()}
     */
    PayUnifiedOrderResult unifiedPay(PayUnifiedOrderCommand command);

    /**
     * 查询支付订单详情，并按需主动向渠道同步最新状态。
     *
     * @param command 订单查询指令
     * @return 订单详情结果；扩展不可用时返回 {@link PayOrderDetailResult#unavailable()}
     */
    PayOrderDetailResult queryOrder(PayOrderQueryCommand command);

    /**
     * 关闭未支付订单。
     *
     * @param command 关单指令
     * @return 关单结果；扩展不可用时返回 {@link PayOrderCloseResult#unavailable()}
     */
    PayOrderCloseResult closeOrder(PayOrderCloseCommand command);

    /**
     * 发起全额或部分原路退款。
     *
     * @param command 退款指令
     * @return 退款结果；扩展不可用时返回 {@link PayRefundResult#unavailable()}
     */
    PayRefundResult refund(PayRefundCommand command);

    /**
     * 查询退款单状态，并按需主动向渠道同步终态。
     *
     * @param command 退款查询指令
     * @return 退款详情结果；扩展不可用时返回 {@link PayRefundResult#unavailable()}
     */
    PayRefundResult queryRefund(PayRefundQueryCommand command);

    /**
     * 仅限非生产环境（或显式放行测试）确认 {@code MOCK} 渠道支付单，内部经 HMAC 代签穿透真实回调验签与结算管道。
     *
     * @param command 模拟确认支付指令
     * @return 确认结果；扩展不可用时返回 {@link PayMockConfirmResult#unavailable()}
     */
    default PayMockConfirmResult confirmMockPayment(PayMockConfirmCommand command) {
        return PayMockConfirmResult.unavailable();
    }

    /**
     * 查询指定租户当前可用且已启用的支付渠道列表（只读探测，缺省返回空列表）。
     *
     * @param tenantId 目标租户主键ID
     * @return 可用支付渠道列表（无可用渠道时返回空不可变列表）
     */
    default List<PayChannelType> listAvailableChannels(long tenantId) {
        return listAvailableChannels(tenantId, null);
    }

    /**
     * 按租户与可选显式商户编码查询当前可用支付渠道列表（与实际下单路由保持同源，缺省返回空列表）。
     *
     * @param tenantId     目标租户主键ID
     * @param merchantCode 可选指定商户编码（为空时按租户默认启用商户探测）
     * @return 可用支付渠道列表（无可用渠道时返回空不可变列表）
     */
    default List<PayChannelType> listAvailableChannels(long tenantId, String merchantCode) {
        return List.of();
    }
}
