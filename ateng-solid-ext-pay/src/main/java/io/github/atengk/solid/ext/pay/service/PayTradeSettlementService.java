package io.github.atengk.solid.ext.pay.service;

import com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper;
import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import io.github.atengk.boot.core.context.TenantContextHolder;
import io.github.atengk.solid.common.event.DomainEvent;
import io.github.atengk.solid.common.event.DomainEventPublisher;
import io.github.atengk.solid.common.spi.open.OpenWebhookEventPublisher;
import io.github.atengk.solid.common.spi.pay.PayChannelType;
import io.github.atengk.solid.common.spi.pay.PayClosedEvent;
import io.github.atengk.solid.common.spi.pay.PayOrderRefundState;
import io.github.atengk.solid.common.spi.pay.PayOrderState;
import io.github.atengk.solid.common.spi.pay.PayRefundState;
import io.github.atengk.solid.common.spi.pay.PayRefundedEvent;
import io.github.atengk.solid.common.spi.pay.PaySucceededEvent;
import io.github.atengk.solid.ext.pay.entity.ExtPayOrder;
import io.github.atengk.solid.ext.pay.entity.ExtPayRefund;
import io.github.atengk.solid.ext.pay.mapper.ExtPayOrderMapper;
import io.github.atengk.solid.ext.pay.mapper.ExtPayRefundMapper;
import io.github.atengk.solid.ext.pay.support.ExtPayWebhookEventDescriptor;
import io.github.atengk.solid.ext.pay.support.PayLogicalKeySupport;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.slf4j.MDC;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.util.StringUtils;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Clock;
import java.time.LocalDateTime;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 支付订单与退款单短事务 CAS 状态机结算服务。
 * <p>
 * 仅依赖 Mapper 与可选事件发布门面，零依赖 {@code PayTemplate}/{@code PayCallbackHandler}，
 * 杜绝循环依赖并确保所有领域事件与出站 Webhook 严格挂接在物理事务提交后（{@code afterCommit}）触发。
 * </p>
 *
 * @author Ateng
 * @since 2026-12-17
 */
@Slf4j
@RequiredArgsConstructor
public class PayTradeSettlementService {

    private static final String TRACE_ID_MDC_KEY = "traceId";

    private final ExtPayOrderMapper orderMapper;
    private final ExtPayRefundMapper refundMapper;
    private final ObjectProvider<DomainEventPublisher> domainEventPublisherProvider;
    private final ObjectProvider<OpenWebhookEventPublisher> webhookEventPublisherProvider;
    private final Clock clock;

    /**
     * 幂等推进支付订单至 {@code SUCCESS} 终态并在事务提交后释放领域事件与出站 Webhook。
     *
     * @param tenantId       所属租户主键
     * @param payOrderNo     平台支付单号
     * @param paidAmount     渠道实付金额（元，允许为空则回退订单应付金额）
     * @param channelTradeNo 渠道交易流水号
     * @param payerIdentity  买家脱敏标识
     * @param payTime        渠道支付成功时间
     * @return 结算结果
     */
    @Transactional(rollbackFor = Exception.class)
    public SettlementResult settlePaymentSuccess(
            Long tenantId,
            String payOrderNo,
            BigDecimal paidAmount,
            String channelTradeNo,
            String payerIdentity,
            LocalDateTime payTime
    ) {
        if (tenantId == null || !StringUtils.hasText(payOrderNo)) {
            return SettlementResult.failed("支付单号或租户缺失");
        }
        return TenantContextHolder.runWithTenant(tenantId, () -> {
            ExtPayOrder order = findOrderByNo(tenantId, payOrderNo);
            if (order == null) {
                return SettlementResult.failed("未找到支付订单: " + payOrderNo);
            }
            if (PayOrderState.SUCCESS.name().equals(order.getStatus())) {
                return SettlementResult.ignoredDuplicate("支付订单已处于 SUCCESS 终态");
            }
            BigDecimal effectivePaid = paidAmount != null
                    ? paidAmount.setScale(2, RoundingMode.HALF_UP)
                    : order.getTotalAmount();
            if (paidAmount != null && effectivePaid.compareTo(order.getTotalAmount()) != 0) {
                log.warn("支付回调实付金额与订单金额不一致: payOrderNo={}, orderAmount={}, callbackAmount={}",
                        payOrderNo, order.getTotalAmount(), effectivePaid);
                return SettlementResult.failed("回调实付金额与订单应付金额不一致");
            }

            LocalDateTime effectivePayTime = payTime != null ? payTime : LocalDateTime.now(clock);
            LambdaUpdateWrapper<ExtPayOrder> update = Wrappers.<ExtPayOrder>lambdaUpdate()
                    .eq(ExtPayOrder::getId, order.getId())
                    .eq(ExtPayOrder::getTenantId, tenantId)
                    .eq(ExtPayOrder::getStatus, PayOrderState.WAITING.name())
                    .set(ExtPayOrder::getStatus, PayOrderState.SUCCESS.name())
                    .set(ExtPayOrder::getPaidAmount, effectivePaid)
                    .set(ExtPayOrder::getPayTime, effectivePayTime);
            if (StringUtils.hasText(channelTradeNo)) {
                update.set(ExtPayOrder::getChannelTradeNo, channelTradeNo.trim());
            }
            if (StringUtils.hasText(payerIdentity)) {
                update.set(ExtPayOrder::getPayerIdentity, payerIdentity.trim());
            }
            int updated = orderMapper.update(null, update);
            if (updated == 0) {
                ExtPayOrder latest = findOrderByNo(tenantId, payOrderNo);
                if (latest != null && PayOrderState.SUCCESS.name().equals(latest.getStatus())) {
                    return SettlementResult.ignoredDuplicate("支付订单并发已推进至 SUCCESS 终态");
                }
                return SettlementResult.failed("订单当前状态不允许推进至 SUCCESS: "
                        + (latest != null ? latest.getStatus() : "UNKNOWN"));
            }

            PayChannelType channelType = PayLogicalKeySupport.parseChannelTypeStrict(order.getChannelType());
            publishDomainEventAfterCommit(PaySucceededEvent.builder()
                    .tenantId(tenantId)
                    .traceId(MDC.get(TRACE_ID_MDC_KEY))
                    .payOrderNo(payOrderNo)
                    .bizType(order.getBizType())
                    .bizOrderNo(order.getBizOrderNo())
                    .channel(channelType)
                    .merchantCode(order.getMerchantCode())
                    .paidAmount(effectivePaid)
                    .channelTradeNo(channelTradeNo)
                    .attach(order.getAttach())
                    .payTime(effectivePayTime)
                    .build());

            Map<String, Object> webhookPayload = new LinkedHashMap<>();
            webhookPayload.put("payOrderNo", payOrderNo);
            webhookPayload.put("bizType", order.getBizType());
            webhookPayload.put("bizOrderNo", order.getBizOrderNo());
            webhookPayload.put("channel", channelType.name());
            webhookPayload.put("merchantCode", order.getMerchantCode());
            webhookPayload.put("paidAmount", effectivePaid);
            webhookPayload.put("channelTradeNo", channelTradeNo);
            webhookPayload.put("payTime", effectivePayTime);
            publishWebhook(tenantId, payOrderNo + ":" + ExtPayWebhookEventDescriptor.EVENT_PAY_ORDER_SUCCEEDED,
                    ExtPayWebhookEventDescriptor.EVENT_PAY_ORDER_SUCCEEDED, webhookPayload);

            return SettlementResult.processed(payOrderNo, null, channelTradeNo);
        });
    }

    /**
     * 幂等推进 {@code WAITING} 支付订单至 {@code CLOSED} 或 {@code EXPIRED} 终态并释放事件与 Webhook。
     *
     * @param tenantId         所属租户主键
     * @param payOrderNo       平台支付单号
     * @param targetCloseState 目标关闭状态（仅允许 {@code CLOSED} 或 {@code EXPIRED}）
     * @param closeReason      关单原因
     * @param closeTime        关单时间
     * @return 结算结果
     */
    @Transactional(rollbackFor = Exception.class)
    public SettlementResult settleOrderClosed(
            Long tenantId,
            String payOrderNo,
            PayOrderState targetCloseState,
            String closeReason,
            LocalDateTime closeTime
    ) {
        if (tenantId == null || !StringUtils.hasText(payOrderNo)) {
            return SettlementResult.failed("支付单号或租户缺失");
        }
        PayOrderState finalState = targetCloseState == PayOrderState.EXPIRED
                ? PayOrderState.EXPIRED
                : PayOrderState.CLOSED;
        return TenantContextHolder.runWithTenant(tenantId, () -> {
            ExtPayOrder order = findOrderByNo(tenantId, payOrderNo);
            if (order == null) {
                return SettlementResult.failed("未找到支付订单: " + payOrderNo);
            }
            if (PayOrderState.SUCCESS.name().equals(order.getStatus())) {
                return SettlementResult.ignoredDuplicate("支付订单已支付成功，忽略关单通知");
            }
            if (PayOrderState.CLOSED.name().equals(order.getStatus())
                    || PayOrderState.EXPIRED.name().equals(order.getStatus())) {
                return SettlementResult.ignoredDuplicate("支付订单已处于关闭终态");
            }

            LocalDateTime effectiveCloseTime = closeTime != null ? closeTime : LocalDateTime.now(clock);
            String trimmedReason = PayLogicalKeySupport.trimToNull(closeReason);
            LambdaUpdateWrapper<ExtPayOrder> update = Wrappers.<ExtPayOrder>lambdaUpdate()
                    .eq(ExtPayOrder::getId, order.getId())
                    .eq(ExtPayOrder::getTenantId, tenantId)
                    .eq(ExtPayOrder::getStatus, PayOrderState.WAITING.name())
                    .set(ExtPayOrder::getStatus, finalState.name())
                    .set(ExtPayOrder::getCloseTime, effectiveCloseTime)
                    .set(ExtPayOrder::getCloseReason, trimmedReason);
            int updated = orderMapper.update(null, update);
            if (updated == 0) {
                return SettlementResult.ignoredDuplicate("支付订单状态已变更，忽略关单推进");
            }

            publishDomainEventAfterCommit(PayClosedEvent.builder()
                    .tenantId(tenantId)
                    .traceId(MDC.get(TRACE_ID_MDC_KEY))
                    .payOrderNo(payOrderNo)
                    .bizType(order.getBizType())
                    .bizOrderNo(order.getBizOrderNo())
                    .closeStatus(finalState)
                    .closeTime(effectiveCloseTime)
                    .build());

            Map<String, Object> webhookPayload = new LinkedHashMap<>();
            webhookPayload.put("payOrderNo", payOrderNo);
            webhookPayload.put("bizType", order.getBizType());
            webhookPayload.put("bizOrderNo", order.getBizOrderNo());
            webhookPayload.put("closeStatus", finalState.name());
            webhookPayload.put("closeReason", trimmedReason);
            webhookPayload.put("closeTime", effectiveCloseTime);
            publishWebhook(tenantId, payOrderNo + ":" + ExtPayWebhookEventDescriptor.EVENT_PAY_ORDER_CLOSED,
                    ExtPayWebhookEventDescriptor.EVENT_PAY_ORDER_CLOSED, webhookPayload);

            return SettlementResult.processed(payOrderNo, null, order.getChannelTradeNo());
        });
    }

    /**
     * 幂等推进退款单至 {@code SUCCESS} 并在同一短事务内重算主单 {@code refunded_amount} 与正交 {@code refund_status}。
     *
     * @param tenantId            所属租户主键
     * @param payOrderNo          关联支付单号（可空，按退款单读取）
     * @param refundNo            平台退款单号
     * @param refundAmount        回调确认退款金额（可空）
     * @param channelRefundNo     渠道退款流水号
     * @param userReceivedAccount 渠道返回退款入账账户描述
     * @param refundTime          退款成功时间
     * @return 结算结果
     */
    @Transactional(rollbackFor = Exception.class)
    public SettlementResult settleRefundSuccess(
            Long tenantId,
            String payOrderNo,
            String refundNo,
            BigDecimal refundAmount,
            String channelRefundNo,
            String userReceivedAccount,
            LocalDateTime refundTime
    ) {
        if (tenantId == null || !StringUtils.hasText(refundNo)) {
            return SettlementResult.failed("退款单号或租户缺失");
        }
        return TenantContextHolder.runWithTenant(tenantId, () -> {
            ExtPayRefund refund = findRefundByNo(tenantId, refundNo);
            if (refund == null) {
                return SettlementResult.failed("未找到退款单: " + refundNo);
            }
            if (PayRefundState.SUCCESS.name().equals(refund.getStatus())) {
                return SettlementResult.ignoredDuplicate("退款单已处于 SUCCESS 终态");
            }
            if (!PayRefundState.PENDING.name().equals(refund.getStatus())) {
                return SettlementResult.failed("退款单当前状态不允许推进至 SUCCESS: " + refund.getStatus());
            }
            if (refundAmount != null && refundAmount.compareTo(refund.getRefundAmount()) != 0) {
                log.warn("退款回调金额与退款单不一致: refundNo={}, localAmount={}, callbackAmount={}",
                        refundNo, refund.getRefundAmount(), refundAmount);
                return SettlementResult.failed("回调退款金额与退款单金额不一致");
            }

            LocalDateTime effectiveRefundTime = refundTime != null ? refundTime : LocalDateTime.now(clock);
            LambdaUpdateWrapper<ExtPayRefund> updateRefund = Wrappers.<ExtPayRefund>lambdaUpdate()
                    .eq(ExtPayRefund::getId, refund.getId())
                    .eq(ExtPayRefund::getTenantId, tenantId)
                    .eq(ExtPayRefund::getStatus, PayRefundState.PENDING.name())
                    .set(ExtPayRefund::getStatus, PayRefundState.SUCCESS.name())
                    .set(ExtPayRefund::getRefundTime, effectiveRefundTime)
                    .set(ExtPayRefund::getFailReason, null);
            if (StringUtils.hasText(channelRefundNo)) {
                updateRefund.set(ExtPayRefund::getChannelRefundNo, channelRefundNo.trim());
            }
            if (StringUtils.hasText(userReceivedAccount)) {
                updateRefund.set(ExtPayRefund::getUserReceivedAccount, userReceivedAccount.trim());
            }
            int updated = refundMapper.update(null, updateRefund);
            if (updated == 0) {
                ExtPayRefund latest = findRefundByNo(tenantId, refundNo);
                if (latest != null && PayRefundState.SUCCESS.name().equals(latest.getStatus())) {
                    return SettlementResult.ignoredDuplicate("退款单并发已推进至 SUCCESS 终态");
                }
                return SettlementResult.failed("退款单并发更新失败");
            }

            String targetOrderNo = StringUtils.hasText(payOrderNo) ? payOrderNo : refund.getPayOrderNo();
            ExtPayOrder order = findOrderByNo(tenantId, targetOrderNo);
            if (order == null) {
                return SettlementResult.failed("关联支付订单不存在: " + targetOrderNo);
            }

            // 重新聚合该订单所有成功退款金额，确保并发场景下 refunded_amount 绝对准确
            List<ExtPayRefund> succeededRefunds = refundMapper.selectList(
                    Wrappers.<ExtPayRefund>lambdaQuery()
                            .eq(ExtPayRefund::getTenantId, tenantId)
                            .eq(ExtPayRefund::getPayOrderNo, order.getPayOrderNo())
                            .eq(ExtPayRefund::getStatus, PayRefundState.SUCCESS.name())
            );
            BigDecimal totalRefunded = succeededRefunds.stream()
                    .map(ExtPayRefund::getRefundAmount)
                    .reduce(BigDecimal.ZERO, BigDecimal::add)
                    .setScale(2, RoundingMode.HALF_UP);
            PayOrderRefundState orderRefundState = totalRefunded.compareTo(order.getPaidAmount()) >= 0
                    ? PayOrderRefundState.FULL
                    : PayOrderRefundState.PARTIAL;

            // 严守正交状态模型：主单 status 恒维持 SUCCESS，仅推进 refund_status
            orderMapper.update(null, Wrappers.<ExtPayOrder>lambdaUpdate()
                    .eq(ExtPayOrder::getId, order.getId())
                    .eq(ExtPayOrder::getTenantId, tenantId)
                    .set(ExtPayOrder::getRefundedAmount, totalRefunded)
                    .set(ExtPayOrder::getRefundStatus, orderRefundState.name()));

            publishDomainEventAfterCommit(PayRefundedEvent.builder()
                    .tenantId(tenantId)
                    .traceId(MDC.get(TRACE_ID_MDC_KEY))
                    .refundNo(refundNo)
                    .payOrderNo(order.getPayOrderNo())
                    .bizType(order.getBizType())
                    .bizOrderNo(order.getBizOrderNo())
                    .refundAmount(refund.getRefundAmount())
                    .totalRefundedAmount(totalRefunded)
                    .orderRefundStatus(orderRefundState)
                    .refundTime(effectiveRefundTime)
                    .build());

            Map<String, Object> webhookPayload = new LinkedHashMap<>();
            webhookPayload.put("refundNo", refundNo);
            webhookPayload.put("payOrderNo", order.getPayOrderNo());
            webhookPayload.put("bizType", order.getBizType());
            webhookPayload.put("bizOrderNo", order.getBizOrderNo());
            webhookPayload.put("refundAmount", refund.getRefundAmount());
            webhookPayload.put("totalRefundedAmount", totalRefunded);
            webhookPayload.put("orderRefundStatus", orderRefundState.name());
            webhookPayload.put("channelRefundNo", channelRefundNo);
            webhookPayload.put("refundTime", effectiveRefundTime);
            publishWebhook(tenantId, refundNo + ":" + ExtPayWebhookEventDescriptor.EVENT_PAY_REFUND_SUCCEEDED,
                    ExtPayWebhookEventDescriptor.EVENT_PAY_REFUND_SUCCEEDED, webhookPayload);

            return SettlementResult.processed(order.getPayOrderNo(), refundNo, channelRefundNo);
        });
    }

    /**
     * 幂等将 {@code PENDING} 退款单标记为 {@code FAILED} 以释放待退占用额度。
     *
     * @param tenantId   所属租户主键
     * @param refundNo   平台退款单号
     * @param failReason 失败原因摘要
     * @return 结算结果
     */
    @Transactional(rollbackFor = Exception.class)
    public SettlementResult settleRefundFailed(Long tenantId, String refundNo, String failReason) {
        if (tenantId == null || !StringUtils.hasText(refundNo)) {
            return SettlementResult.failed("退款单号或租户缺失");
        }
        return TenantContextHolder.runWithTenant(tenantId, () -> {
            ExtPayRefund refund = findRefundByNo(tenantId, refundNo);
            if (refund == null) {
                return SettlementResult.failed("未找到退款单: " + refundNo);
            }
            if (PayRefundState.SUCCESS.name().equals(refund.getStatus())
                    || PayRefundState.FAILED.name().equals(refund.getStatus())) {
                return SettlementResult.ignoredDuplicate("退款单已处于终态: " + refund.getStatus());
            }
            String safeReason = truncateReason(failReason);
            int updated = refundMapper.update(null, Wrappers.<ExtPayRefund>lambdaUpdate()
                    .eq(ExtPayRefund::getId, refund.getId())
                    .eq(ExtPayRefund::getTenantId, tenantId)
                    .eq(ExtPayRefund::getStatus, PayRefundState.PENDING.name())
                    .set(ExtPayRefund::getStatus, PayRefundState.FAILED.name())
                    .set(ExtPayRefund::getFailReason, safeReason));
            if (updated == 0) {
                return SettlementResult.ignoredDuplicate("退款单状态已变更");
            }
            return SettlementResult.processed(refund.getPayOrderNo(), refundNo, refund.getChannelRefundNo());
        });
    }

    private ExtPayOrder findOrderByNo(Long tenantId, String payOrderNo) {
        return orderMapper.selectOne(Wrappers.<ExtPayOrder>lambdaQuery()
                .eq(ExtPayOrder::getTenantId, tenantId)
                .eq(ExtPayOrder::getPayOrderNo, payOrderNo)
                .last("LIMIT 1"));
    }

    private ExtPayRefund findRefundByNo(Long tenantId, String refundNo) {
        return refundMapper.selectOne(Wrappers.<ExtPayRefund>lambdaQuery()
                .eq(ExtPayRefund::getTenantId, tenantId)
                .eq(ExtPayRefund::getRefundNo, refundNo)
                .last("LIMIT 1"));
    }

    private void publishDomainEventAfterCommit(DomainEvent event) {
        DomainEventPublisher publisher = domainEventPublisherProvider != null
                ? domainEventPublisherProvider.getIfAvailable()
                : null;
        if (publisher == null) {
            return;
        }
        try {
            publisher.publishAfterCommit(event);
        } catch (Exception ex) {
            log.warn("发布支付领域事件失败（不回滚已提交资金状态）: event={}, error={}",
                    event.getClass().getSimpleName(), ex.getMessage());
        }
    }

    private void publishWebhook(Long tenantId, String eventId, String eventType, Map<String, Object> payload) {
        OpenWebhookEventPublisher publisher = webhookEventPublisherProvider != null
                ? webhookEventPublisherProvider.getIfAvailable()
                : null;
        if (publisher == null) {
            return;
        }
        try {
            publisher.publish(tenantId, eventId, eventType, payload);
        } catch (Exception ex) {
            log.warn("发布支付出站 Webhook 事件失败（不回滚已提交资金状态）: eventId={}, eventType={}, error={}",
                    eventId, eventType, ex.getMessage());
        }
    }

    private static String truncateReason(String reason) {
        String trimmed = PayLogicalKeySupport.trimToNull(reason);
        if (trimmed == null) {
            return "渠道退款失败";
        }
        return trimmed.length() <= 480 ? trimmed : trimmed.substring(0, 480);
    }

    /**
     * 状态机结算枚举。
     */
    public enum SettlementOutcome {
        PROCESSED,
        IGNORED_DUPLICATE,
        FAILED
    }

    /**
     * 状态机结算回执。
     *
     * @param outcome        推进结果
     * @param payOrderNo     关联支付单号
     * @param refundNo       关联退款单号
     * @param channelTradeNo 渠道流水号
     * @param message        说明或失败摘要
     */
    public record SettlementResult(
            SettlementOutcome outcome,
            String payOrderNo,
            String refundNo,
            String channelTradeNo,
            String message
    ) {
        public static SettlementResult processed(String payOrderNo, String refundNo, String channelTradeNo) {
            return new SettlementResult(SettlementOutcome.PROCESSED, payOrderNo, refundNo, channelTradeNo, "处理成功");
        }

        public static SettlementResult ignoredDuplicate(String message) {
            return new SettlementResult(SettlementOutcome.IGNORED_DUPLICATE, null, null, null, message);
        }

        public static SettlementResult failed(String message) {
            return new SettlementResult(SettlementOutcome.FAILED, null, null, null, message);
        }

        public boolean isProcessed() {
            return outcome == SettlementOutcome.PROCESSED;
        }

        public boolean isIgnoredDuplicate() {
            return outcome == SettlementOutcome.IGNORED_DUPLICATE;
        }

        public boolean isFailed() {
            return outcome == SettlementOutcome.FAILED;
        }
    }
}
