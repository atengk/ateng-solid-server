package io.github.atengk.solid.ext.pay.listener;

import io.github.atengk.boot.core.context.TenantContextHolder;
import io.github.atengk.boot.pay.model.callback.OrderClosedCallback;
import io.github.atengk.boot.pay.model.callback.PayCallbackResult;
import io.github.atengk.boot.pay.model.callback.PaymentSuccessCallback;
import io.github.atengk.boot.pay.model.callback.RefundSuccessCallback;
import io.github.atengk.boot.pay.spi.PayCallbackListener;
import io.github.atengk.solid.common.spi.pay.PayOrderState;
import io.github.atengk.solid.ext.pay.service.PayTradeSettlementService;
import io.github.atengk.solid.ext.pay.support.PayLogicalKeySupport;
import io.github.atengk.solid.ext.pay.support.PayNoGenerator;
import io.github.atengk.solid.ext.pay.support.PayNotifyExecutionContext;
import lombok.RequiredArgsConstructor;

import java.time.Clock;
import java.time.LocalDateTime;
import java.util.Locale;
import java.util.Optional;

/**
 * 支付底座 {@link PayCallbackListener} 桥接适配器，将已验签微信/支付宝回调委派至短事务 CAS 状态机结算。
 *
 * @author Ateng
 * @since 2026-12-17
 */
@RequiredArgsConstructor
public class ExtPayCallbackListener implements PayCallbackListener {

    private final PayTradeSettlementService settlementService;
    private final Clock clock;

    @Override
    public PayCallbackResult onPaymentSuccess(PaymentSuccessCallback callback) {
        if (callback == null) {
            return PayCallbackResult.fail("支付成功回调载荷为空");
        }
        Long tenantId = resolveTenantId(callback.getMerchantKey());
        if (tenantId == null) {
            return PayCallbackResult.fail("无法解析回调商户所属租户");
        }
        LocalDateTime payTime = PayNoGenerator.parseChannelTime(callback.getPayTime(), clock);
        PayTradeSettlementService.SettlementResult result = settlementService.settlePaymentSuccess(
                tenantId,
                callback.getOutTradeNo(),
                callback.getAmount(),
                callback.getTransactionId(),
                callback.getPayerId(),
                payTime
        );
        recordContext("PAYMENT", callback.getOutTradeNo(), null, callback.getTransactionId(), result);
        return toCallbackResult(result);
    }

    @Override
    public PayCallbackResult onRefundSuccess(RefundSuccessCallback callback) {
        if (callback == null) {
            return PayCallbackResult.fail("退款回调载荷为空");
        }
        Long tenantId = resolveTenantId(callback.getMerchantKey());
        if (tenantId == null) {
            return PayCallbackResult.fail("无法解析退款回调商户所属租户");
        }
        String rawStatus = callback.getRefundStatus() != null
                ? callback.getRefundStatus().trim().toUpperCase(Locale.ROOT)
                : "SUCCESS";
        PayTradeSettlementService.SettlementResult result;
        if ("CLOSED".equals(rawStatus) || "ABNORMAL".equals(rawStatus) || "FAILED".equals(rawStatus)) {
            result = settlementService.settleRefundFailed(
                    tenantId, callback.getOutRefundNo(), "渠道退款通知终态: " + rawStatus);
        } else {
            LocalDateTime refundTime = PayNoGenerator.parseChannelTime(callback.getRefundTime(), clock);
            result = settlementService.settleRefundSuccess(
                    tenantId,
                    callback.getOutTradeNo(),
                    callback.getOutRefundNo(),
                    callback.getRefundAmount(),
                    callback.getRefundId(),
                    null,
                    refundTime
            );
        }
        recordContext("REFUND", callback.getOutTradeNo(), callback.getOutRefundNo(), callback.getRefundId(), result);
        return toCallbackResult(result);
    }

    @Override
    public PayCallbackResult onOrderClosed(OrderClosedCallback callback) {
        if (callback == null) {
            return PayCallbackResult.fail("关单回调载荷为空");
        }
        Long tenantId = resolveTenantId(callback.getMerchantKey());
        if (tenantId == null) {
            return PayCallbackResult.fail("无法解析关单回调商户所属租户");
        }
        LocalDateTime closeTime = PayNoGenerator.parseChannelTime(callback.getCloseTime(), clock);
        PayTradeSettlementService.SettlementResult result = settlementService.settleOrderClosed(
                tenantId,
                callback.getOutTradeNo(),
                PayOrderState.CLOSED,
                callback.getCloseReason(),
                closeTime
        );
        recordContext("ORDER_CLOSED", callback.getOutTradeNo(), null, callback.getTransactionId(), result);
        return toCallbackResult(result);
    }

    private Long resolveTenantId(String merchantKey) {
        Optional<PayLogicalKeySupport.ParsedLogicalKey> parsed = PayLogicalKeySupport.parseLogicalKey(merchantKey);
        if (parsed.isPresent()) {
            return parsed.get().tenantId();
        }
        return TenantContextHolder.getTenantIdAsLong();
    }

    private static void recordContext(
            String eventType,
            String payOrderNo,
            String refundNo,
            String channelTradeNo,
            PayTradeSettlementService.SettlementResult result
    ) {
        PayNotifyExecutionContext.Capture capture = PayNotifyExecutionContext.current();
        if (capture != null) {
            capture.record(
                    eventType,
                    payOrderNo,
                    refundNo,
                    channelTradeNo,
                    result.outcome().name(),
                    result.isFailed() ? result.message() : null
            );
        }
    }

    private static PayCallbackResult toCallbackResult(PayTradeSettlementService.SettlementResult result) {
        if (result.isProcessed()) {
            return PayCallbackResult.success(result.message());
        }
        if (result.isIgnoredDuplicate()) {
            return PayCallbackResult.ignore(result.message());
        }
        return PayCallbackResult.fail(result.message());
    }
}
