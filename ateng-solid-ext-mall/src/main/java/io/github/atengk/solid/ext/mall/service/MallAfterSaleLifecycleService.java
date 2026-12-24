package io.github.atengk.solid.ext.mall.service;

import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import io.github.atengk.boot.core.context.TenantContextHolder;
import io.github.atengk.boot.core.exception.BusinessException;
import io.github.atengk.solid.common.spi.pay.PayGatewayService;
import io.github.atengk.solid.common.spi.pay.PayRefundCommand;
import io.github.atengk.solid.common.spi.pay.PayRefundQueryCommand;
import io.github.atengk.solid.common.spi.pay.PayRefundResult;
import io.github.atengk.solid.common.spi.pay.PayRefundState;
import io.github.atengk.solid.ext.mall.entity.ExtMallAfterSale;
import io.github.atengk.solid.ext.mall.entity.ExtMallOrder;
import io.github.atengk.solid.ext.mall.entity.ExtMallOrderItem;
import io.github.atengk.solid.ext.mall.enums.ExtMallResultCode;
import io.github.atengk.solid.ext.mall.enums.MallAfterSaleStatus;
import io.github.atengk.solid.ext.mall.enums.MallAfterSaleType;
import io.github.atengk.solid.ext.mall.enums.MallOrderAfterSaleStatus;
import io.github.atengk.solid.ext.mall.enums.MallOrderStatus;
import io.github.atengk.solid.ext.mall.mapper.ExtMallAfterSaleMapper;
import io.github.atengk.solid.ext.mall.mapper.ExtMallOrderItemMapper;
import io.github.atengk.solid.ext.mall.mapper.ExtMallOrderMapper;
import io.github.atengk.solid.ext.mall.mapper.ExtMallSkuMapper;
import io.github.atengk.solid.ext.mall.mapper.ExtMallSpuMapper;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.util.CollectionUtils;
import org.springframework.util.StringUtils;

import java.time.LocalDateTime;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Supplier;

/**
 * 商城整单售后退款收敛引擎（零循环依赖）：
 * 统一承载退款触发（递增 {@code retry_seq} 幂等流水号）、{@code REFUND_ONLY}/{@code RETURN_REFUND} 差异回库、
 * 安全扣减销量、主单收口 {@code CLOSED/REFUNDED} 与异步退款失败回退重试。
 *
 * @author Ateng
 * @since 2026-12-25
 */
@Slf4j
@RequiredArgsConstructor
public class MallAfterSaleLifecycleService {

    private static final int MAX_FAIL_REASON_LEN = 500;
    private static final String CLOSE_REASON_REFUNDED = "售后退款完成";

    private final ExtMallAfterSaleMapper afterSaleMapper;
    private final ExtMallOrderMapper orderMapper;
    private final ExtMallOrderItemMapper orderItemMapper;
    private final ExtMallSkuMapper skuMapper;
    private final ExtMallSpuMapper spuMapper;
    private final ObjectProvider<PayGatewayService> payGatewayServiceProvider;
    private final TransactionTemplate transactionTemplate;

    /**
     * 触发原路退款（短事务 CAS 进 {@code REFUNDING} 并递增重试序号，事务外调用统一支付退款 SPI）。
     *
     * @param tenantId     所属租户主键
     * @param afterSaleId  售后单主键
     * @param refundReason 退款说明
     */
    public void triggerPayRefund(long tenantId, Long afterSaleId, String refundReason) {
        PayGatewayService gateway = requirePayGateway();
        RefundDispatchContext ctx = executeInTransaction(() -> TenantContextHolder.runWithTenant(tenantId, () -> {
            ExtMallAfterSale afterSale = afterSaleMapper.selectOne(
                    Wrappers.<ExtMallAfterSale>lambdaQuery()
                            .eq(ExtMallAfterSale::getTenantId, tenantId)
                            .eq(ExtMallAfterSale::getId, afterSaleId)
            );
            if (afterSale == null) {
                throw new BusinessException(ExtMallResultCode.AFTER_SALE_NOT_FOUND);
            }
            String expectedStatus = MallAfterSaleType.REFUND_ONLY.getCode().equals(afterSale.getAfterSaleType())
                    ? MallAfterSaleStatus.APPLIED.getCode()
                    : MallAfterSaleStatus.APPROVED.getCode();
            if (!expectedStatus.equals(afterSale.getStatus())) {
                throw new BusinessException(ExtMallResultCode.AFTER_SALE_STATE_NOT_ALLOWED);
            }
            ExtMallOrder order = orderMapper.selectOne(
                    Wrappers.<ExtMallOrder>lambdaQuery()
                            .eq(ExtMallOrder::getTenantId, tenantId)
                            .eq(ExtMallOrder::getId, afterSale.getOrderId())
            );
            if (order == null || !StringUtils.hasText(order.getPayOrderNo())) {
                throw new BusinessException(ExtMallResultCode.ORDER_STATE_NOT_ALLOWED, "订单未产生支付流水，无法原路退款");
            }
            int nextSeq = (afterSale.getRetrySeq() != null ? afterSale.getRetrySeq() : 0) + 1;
            String outRefundBizNo = afterSale.getAfterSaleNo() + "-R" + nextSeq;
            int updated = afterSaleMapper.update(
                    null,
                    Wrappers.<ExtMallAfterSale>lambdaUpdate()
                            .eq(ExtMallAfterSale::getTenantId, tenantId)
                            .eq(ExtMallAfterSale::getId, afterSale.getId())
                            .eq(ExtMallAfterSale::getStatus, expectedStatus)
                            .set(ExtMallAfterSale::getStatus, MallAfterSaleStatus.REFUNDING.getCode())
                            .set(ExtMallAfterSale::getRetrySeq, nextSeq)
                            .set(ExtMallAfterSale::getOutRefundBizNo, outRefundBizNo)
                            .set(ExtMallAfterSale::getRefundFailReason, null)
            );
            if (updated <= 0) {
                throw new BusinessException(ExtMallResultCode.AFTER_SALE_STATE_NOT_ALLOWED);
            }
            return new RefundDispatchContext(afterSale, order.getPayOrderNo(), outRefundBizNo);
        }));

        PayRefundResult result;
        try {
            result = gateway.refund(new PayRefundCommand(
                    tenantId,
                    ctx.payOrderNo(),
                    ctx.outRefundBizNo(),
                    ctx.afterSale().getRefundAmount(),
                    StringUtils.hasText(refundReason) ? refundReason.trim() : ctx.afterSale().getReason()
            ));
        } catch (RuntimeException ex) {
            rollbackFailedRefund(tenantId, ctx.afterSale().getId(), ex.getMessage());
            throw ex;
        }
        if (result == null || !result.available()) {
            rollbackFailedRefund(tenantId, ctx.afterSale().getId(), "支付服务未启用");
            throw new BusinessException(ExtMallResultCode.PAY_SERVICE_UNAVAILABLE);
        }

        if (StringUtils.hasText(result.refundNo())) {
            TenantContextHolder.runWithTenant(tenantId, () -> afterSaleMapper.update(
                    null,
                    Wrappers.<ExtMallAfterSale>lambdaUpdate()
                            .eq(ExtMallAfterSale::getTenantId, tenantId)
                            .eq(ExtMallAfterSale::getId, ctx.afterSale().getId())
                            .set(ExtMallAfterSale::getPayRefundNo, result.refundNo())
            ));
        }

        if (result.status() == PayRefundState.SUCCESS) {
            completeRefundIdempotent(tenantId, ctx.afterSale().getOrderNo(), result.refundNo(), result.refundTime());
        } else if (result.status() == PayRefundState.FAILED) {
            rollbackFailedRefund(tenantId, ctx.afterSale().getId(), result.failReason());
        }
    }

    /**
     * 幂等收敛退款成功终态（仅 {@code REFUND_ONLY} 自动回补库存，{@code RETURN_REFUND} 严禁自动回库）。
     *
     * @param tenantId    所属租户主键
     * @param orderNo     关联商城订单号（可为空）
     * @param payRefundNo 关联支付中心退款单号
     * @param refundTime  退款成功时间
     */
    public void completeRefundIdempotent(
            long tenantId,
            String orderNo,
            String payRefundNo,
            LocalDateTime refundTime
    ) {
        if (!StringUtils.hasText(payRefundNo)) {
            return;
        }
        LocalDateTime effectiveTime = refundTime != null ? refundTime : LocalDateTime.now();
        executeInTransaction(() -> TenantContextHolder.runWithTenant(tenantId, () -> {
            ExtMallAfterSale afterSale = findByRefundNo(tenantId, orderNo, payRefundNo);
            if (afterSale == null) {
                log.warn("收到未知售后退款完成通知: tenantId={}, orderNo={}, payRefundNo={}",
                        tenantId, orderNo, payRefundNo);
                return null;
            }
            if (MallAfterSaleStatus.REFUNDED.getCode().equals(afterSale.getStatus())) {
                return null;
            }
            int updated = afterSaleMapper.update(
                    null,
                    Wrappers.<ExtMallAfterSale>lambdaUpdate()
                            .eq(ExtMallAfterSale::getTenantId, tenantId)
                            .eq(ExtMallAfterSale::getId, afterSale.getId())
                            .in(ExtMallAfterSale::getStatus, List.of(
                                    MallAfterSaleStatus.REFUNDING.getCode(),
                                    MallAfterSaleStatus.APPLIED.getCode(),
                                    MallAfterSaleStatus.APPROVED.getCode()
                            ))
                            .set(ExtMallAfterSale::getStatus, MallAfterSaleStatus.REFUNDED.getCode())
                            .set(ExtMallAfterSale::getPayRefundNo, payRefundNo)
                            .set(ExtMallAfterSale::getRefundFailReason, null)
                            .set(ExtMallAfterSale::getRefundTime, effectiveTime)
            );
            if (updated <= 0) {
                return null;
            }
            boolean restoreStock = MallAfterSaleType.REFUND_ONLY.getCode().equals(afterSale.getAfterSaleType());
            adjustStockAndSalesOnRefund(tenantId, afterSale.getOrderId(), restoreStock);
            orderMapper.update(
                    null,
                    Wrappers.<ExtMallOrder>lambdaUpdate()
                            .eq(ExtMallOrder::getTenantId, tenantId)
                            .eq(ExtMallOrder::getId, afterSale.getOrderId())
                            .set(ExtMallOrder::getStatus, MallOrderStatus.CLOSED.getCode())
                            .set(ExtMallOrder::getCloseTime, effectiveTime)
                            .set(ExtMallOrder::getCloseReason, CLOSE_REASON_REFUNDED)
                            .set(ExtMallOrder::getAfterSaleStatus, MallOrderAfterSaleStatus.REFUNDED.getCode())
            );
            return null;
        }));
    }

    /**
     * 退款失败后回退至可重试态（{@code REFUND_ONLY -> APPLIED}、{@code RETURN_REFUND -> APPROVED}）。
     *
     * @param tenantId    所属租户主键
     * @param afterSaleId 售后单主键
     * @param failReason  失败原因摘要
     */
    public void rollbackFailedRefund(long tenantId, Long afterSaleId, String failReason) {
        String truncated = truncateReason(failReason);
        executeInTransaction(() -> TenantContextHolder.runWithTenant(tenantId, () -> {
            ExtMallAfterSale afterSale = afterSaleMapper.selectOne(
                    Wrappers.<ExtMallAfterSale>lambdaQuery()
                            .eq(ExtMallAfterSale::getTenantId, tenantId)
                            .eq(ExtMallAfterSale::getId, afterSaleId)
            );
            if (afterSale == null || !MallAfterSaleStatus.REFUNDING.getCode().equals(afterSale.getStatus())) {
                return null;
            }
            String fallbackStatus = MallAfterSaleType.REFUND_ONLY.getCode().equals(afterSale.getAfterSaleType())
                    ? MallAfterSaleStatus.APPLIED.getCode()
                    : MallAfterSaleStatus.APPROVED.getCode();
            afterSaleMapper.update(
                    null,
                    Wrappers.<ExtMallAfterSale>lambdaUpdate()
                            .eq(ExtMallAfterSale::getTenantId, tenantId)
                            .eq(ExtMallAfterSale::getId, afterSale.getId())
                            .eq(ExtMallAfterSale::getStatus, MallAfterSaleStatus.REFUNDING.getCode())
                            .set(ExtMallAfterSale::getStatus, fallbackStatus)
                            .set(ExtMallAfterSale::getRefundFailReason, truncated)
            );
            return null;
        }));
    }

    /**
     * 主动查询并同步 {@code REFUNDING} 售后单退款终态。
     *
     * @param tenantId              所属租户主键
     * @param afterSaleId           售后单主键
     * @param throwIfPayUnavailable 支付扩展不可用时是否抛出 {@code 128027}
     */
    public void syncRefundingAfterSale(long tenantId, Long afterSaleId, boolean throwIfPayUnavailable) {
        PayGatewayService gateway = payGatewayServiceProvider != null
                ? payGatewayServiceProvider.getIfAvailable()
                : null;
        if (gateway == null || !gateway.isAvailable()) {
            if (throwIfPayUnavailable) {
                throw new BusinessException(ExtMallResultCode.PAY_SERVICE_UNAVAILABLE);
            }
            return;
        }
        ExtMallAfterSale afterSale = TenantContextHolder.runWithTenant(tenantId, () -> afterSaleMapper.selectOne(
                Wrappers.<ExtMallAfterSale>lambdaQuery()
                        .eq(ExtMallAfterSale::getTenantId, tenantId)
                        .eq(ExtMallAfterSale::getId, afterSaleId)
        ));
        if (afterSale == null
                || !MallAfterSaleStatus.REFUNDING.getCode().equals(afterSale.getStatus())
                || !StringUtils.hasText(afterSale.getPayRefundNo())) {
            return;
        }
        PayRefundResult result = gateway.queryRefund(
                new PayRefundQueryCommand(tenantId, afterSale.getPayRefundNo(), true)
        );
        if (result == null || !result.available()) {
            if (throwIfPayUnavailable) {
                throw new BusinessException(ExtMallResultCode.PAY_SERVICE_UNAVAILABLE);
            }
            return;
        }
        if (result.status() == PayRefundState.SUCCESS) {
            completeRefundIdempotent(tenantId, afterSale.getOrderNo(), afterSale.getPayRefundNo(), result.refundTime());
        } else if (result.status() == PayRefundState.FAILED) {
            rollbackFailedRefund(tenantId, afterSale.getId(), result.failReason());
        }
    }

    private void adjustStockAndSalesOnRefund(long tenantId, Long orderId, boolean restoreStock) {
        List<ExtMallOrderItem> items = orderItemMapper.selectList(
                Wrappers.<ExtMallOrderItem>lambdaQuery()
                        .eq(ExtMallOrderItem::getTenantId, tenantId)
                        .eq(ExtMallOrderItem::getOrderId, orderId)
        );
        if (CollectionUtils.isEmpty(items)) {
            return;
        }
        List<ExtMallOrderItem> sorted = items.stream()
                .sorted(Comparator.comparing(ExtMallOrderItem::getSkuId, Comparator.nullsLast(Long::compareTo)))
                .toList();
        Map<Long, Integer> spuQtyMap = new LinkedHashMap<>();
        for (ExtMallOrderItem item : sorted) {
            if (restoreStock) {
                skuMapper.restoreStockAtomically(tenantId, item.getSkuId(), item.getQty());
            }
            skuMapper.decrementSoldCount(tenantId, item.getSkuId(), item.getQty());
            spuQtyMap.merge(item.getSpuId(), item.getQty(), Integer::sum);
        }
        for (Map.Entry<Long, Integer> entry : spuQtyMap.entrySet()) {
            spuMapper.decrementSalesCount(tenantId, entry.getKey(), entry.getValue());
        }
    }

    private ExtMallAfterSale findByRefundNo(long tenantId, String orderNo, String payRefundNo) {
        if (StringUtils.hasText(orderNo)) {
            ExtMallAfterSale matched = afterSaleMapper.selectOne(
                    Wrappers.<ExtMallAfterSale>lambdaQuery()
                            .eq(ExtMallAfterSale::getTenantId, tenantId)
                            .eq(ExtMallAfterSale::getOrderNo, orderNo)
                            .eq(ExtMallAfterSale::getPayRefundNo, payRefundNo)
            );
            if (matched != null) {
                return matched;
            }
        }
        return afterSaleMapper.selectOne(
                Wrappers.<ExtMallAfterSale>lambdaQuery()
                        .eq(ExtMallAfterSale::getTenantId, tenantId)
                        .eq(ExtMallAfterSale::getPayRefundNo, payRefundNo)
        );
    }

    private PayGatewayService requirePayGateway() {
        PayGatewayService gateway = payGatewayServiceProvider != null
                ? payGatewayServiceProvider.getIfAvailable()
                : null;
        if (gateway == null || !gateway.isAvailable()) {
            throw new BusinessException(ExtMallResultCode.PAY_SERVICE_UNAVAILABLE);
        }
        return gateway;
    }

    private <T> T executeInTransaction(Supplier<T> action) {
        if (transactionTemplate == null) {
            return action.get();
        }
        return transactionTemplate.execute(status -> action.get());
    }

    private static String truncateReason(String raw) {
        if (!StringUtils.hasText(raw)) {
            return "渠道退款失败";
        }
        String trimmed = raw.trim();
        return trimmed.length() > MAX_FAIL_REASON_LEN ? trimmed.substring(0, MAX_FAIL_REASON_LEN) : trimmed;
    }

    private record RefundDispatchContext(ExtMallAfterSale afterSale, String payOrderNo, String outRefundBizNo) {
    }
}
