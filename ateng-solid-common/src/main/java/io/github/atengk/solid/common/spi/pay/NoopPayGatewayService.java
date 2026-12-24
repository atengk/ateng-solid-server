package io.github.atengk.solid.common.spi.pay;

/**
 * {@link PayGatewayService} 的无害空操作兜底实现。
 * <p>
 * 当 {@code ateng-solid-ext-pay} 未装配、停用或被脚手架物理裁剪时自动生效，
 * 保障上游业务调用静默返回不可用结果且不抛异常。
 * </p>
 *
 * @author Ateng
 * @since 2026-12-17
 */
public class NoopPayGatewayService implements PayGatewayService {

    @Override
    public boolean isAvailable() {
        return false;
    }

    @Override
    public PayUnifiedOrderResult unifiedPay(PayUnifiedOrderCommand command) {
        return PayUnifiedOrderResult.unavailable();
    }

    @Override
    public PayOrderDetailResult queryOrder(PayOrderQueryCommand command) {
        return PayOrderDetailResult.unavailable();
    }

    @Override
    public PayOrderCloseResult closeOrder(PayOrderCloseCommand command) {
        return PayOrderCloseResult.unavailable();
    }

    @Override
    public PayRefundResult refund(PayRefundCommand command) {
        return PayRefundResult.unavailable();
    }

    @Override
    public PayRefundResult queryRefund(PayRefundQueryCommand command) {
        return PayRefundResult.unavailable();
    }

    @Override
    public PayMockConfirmResult confirmMockPayment(PayMockConfirmCommand command) {
        return PayMockConfirmResult.unavailable();
    }
}
