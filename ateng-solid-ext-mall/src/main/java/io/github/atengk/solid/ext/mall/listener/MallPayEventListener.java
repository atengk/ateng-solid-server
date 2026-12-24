package io.github.atengk.solid.ext.mall.listener;

import io.github.atengk.boot.core.context.TenantContextHolder;
import io.github.atengk.solid.common.constant.SolidConstants;
import io.github.atengk.solid.common.spi.pay.PayClosedEvent;
import io.github.atengk.solid.common.spi.pay.PayOrderState;
import io.github.atengk.solid.common.spi.pay.PayRefundedEvent;
import io.github.atengk.solid.common.spi.pay.PaySucceededEvent;
import io.github.atengk.solid.ext.mall.service.MallAfterSaleLifecycleService;
import io.github.atengk.solid.ext.mall.service.MallOrderLifecycleService;
import lombok.RequiredArgsConstructor;
import org.springframework.context.event.EventListener;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.util.StringUtils;

/**
 * 支付中心领域事件（{@link PaySucceededEvent} / {@link PayClosedEvent} / {@link PayRefundedEvent}）独立新事务幂等监听器。
 * <p>
 * 因上游 {@code ext-pay} 在 {@code afterCommit} 阶段广播事件，本监听器必须使用
 * {@code @Transactional(propagation = Propagation.REQUIRES_NEW)} 开启独立事务并显式绑定租户上下文，
 * 确保订单状态推进、销量累加、过期回库与售后退款收敛可靠落盘。
 * </p>
 *
 * @author Ateng
 * @since 2026-12-25
 */
@RequiredArgsConstructor
public class MallPayEventListener {

    private final MallOrderLifecycleService lifecycleService;
    private final MallAfterSaleLifecycleService afterSaleLifecycleService;

    /**
     * 监听支付成功终态事件并幂等推进商城订单至 {@code PENDING_SHIP}（已关闭单仅标 {@code pay_anomaly=1}）。
     *
     * @param event 支付成功事件
     */
    @EventListener
    @Transactional(propagation = Propagation.REQUIRES_NEW, rollbackFor = Exception.class)
    public void onPaySucceeded(PaySucceededEvent event) {
        if (event == null
                || !MallOrderLifecycleService.PAY_BIZ_TYPE.equals(event.getBizType())
                || !StringUtils.hasText(event.getBizOrderNo())) {
            return;
        }
        long tenantId = event.getTenantId() != null ? event.getTenantId() : SolidConstants.PLATFORM_TENANT_ID;
        TenantContextHolder.runWithTenant(tenantId, () -> lifecycleService.markOrderPaid(
                tenantId,
                event.getBizOrderNo(),
                event.getPayOrderNo(),
                event.getChannel(),
                event.getPayTime()
        ));
    }

    /**
     * 监听支付关闭事件，仅对 {@code EXPIRED} 超时态且匹配当前 {@code pay_order_no} 与过期的订单执行安全关单回库。
     *
     * @param event 支付关闭事件
     */
    @EventListener
    @Transactional(propagation = Propagation.REQUIRES_NEW, rollbackFor = Exception.class)
    public void onPayClosed(PayClosedEvent event) {
        if (event == null
                || !MallOrderLifecycleService.PAY_BIZ_TYPE.equals(event.getBizType())
                || event.getCloseStatus() != PayOrderState.EXPIRED
                || !StringUtils.hasText(event.getBizOrderNo())
                || !StringUtils.hasText(event.getPayOrderNo())) {
            return;
        }
        long tenantId = event.getTenantId() != null ? event.getTenantId() : SolidConstants.PLATFORM_TENANT_ID;
        TenantContextHolder.runWithTenant(tenantId, () -> lifecycleService.handlePayExpiredCloseEvent(
                tenantId,
                event.getBizOrderNo(),
                event.getPayOrderNo(),
                event.getCloseTime()
        ));
    }

    /**
     * 监听支付退款成功事件并幂等收敛整单售后（仅 {@code REFUND_ONLY} 回补库存，{@code RETURN_REFUND} 不回库）。
     *
     * @param event 支付退款成功事件
     */
    @EventListener
    @Transactional(propagation = Propagation.REQUIRES_NEW, rollbackFor = Exception.class)
    public void onPayRefunded(PayRefundedEvent event) {
        if (event == null
                || !MallOrderLifecycleService.PAY_BIZ_TYPE.equals(event.getBizType())
                || !StringUtils.hasText(event.getRefundNo())) {
            return;
        }
        long tenantId = event.getTenantId() != null ? event.getTenantId() : SolidConstants.PLATFORM_TENANT_ID;
        TenantContextHolder.runWithTenant(tenantId, () -> afterSaleLifecycleService.completeRefundIdempotent(
                tenantId,
                event.getBizOrderNo(),
                event.getRefundNo(),
                event.getRefundTime()
        ));
    }
}
