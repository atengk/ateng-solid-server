package io.github.atengk.solid.ext.mall.service;

import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import io.github.atengk.boot.core.context.TenantContextHolder;
import io.github.atengk.boot.core.exception.BusinessException;
import io.github.atengk.solid.common.spi.pay.PayChannelType;
import io.github.atengk.solid.common.spi.pay.PayGatewayService;
import io.github.atengk.solid.common.spi.pay.PayOrderCloseCommand;
import io.github.atengk.solid.common.spi.pay.PayOrderDetailResult;
import io.github.atengk.solid.common.spi.pay.PayOrderQueryCommand;
import io.github.atengk.solid.common.spi.pay.PayOrderState;
import io.github.atengk.solid.ext.mall.entity.ExtMallOrder;
import io.github.atengk.solid.ext.mall.entity.ExtMallOrderItem;
import io.github.atengk.solid.ext.mall.enums.ExtMallResultCode;
import io.github.atengk.solid.ext.mall.enums.MallOrderStatus;
import io.github.atengk.solid.ext.mall.guard.ExtMallStartupAndProdGuard;
import io.github.atengk.solid.ext.mall.mapper.ExtMallOrderItemMapper;
import io.github.atengk.solid.ext.mall.mapper.ExtMallOrderMapper;
import io.github.atengk.solid.ext.mall.mapper.ExtMallSkuMapper;
import io.github.atengk.solid.ext.mall.mapper.ExtMallSpuMapper;
import io.github.atengk.solid.ext.mall.properties.SolidExtMallProperties;
import io.github.atengk.solid.ext.mall.support.MallLockSupport;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.core.env.Environment;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.util.CollectionUtils;
import org.springframework.util.StringUtils;

import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.function.Supplier;

/**
 * 商城订单核心状态收敛引擎（零循环依赖）：
 * 统一承载支付能力位探测、先查后关防 {@code 126010}、惰性过期、幂等支付推进与极端迟到支付异常标记。
 *
 * @author Ateng
 * @since 2026-12-25
 */
@Slf4j
@RequiredArgsConstructor
public class MallOrderLifecycleService {

    /**
     * 支付中心上游业务域标识
     */
    public static final String PAY_BIZ_TYPE = "MALL_ORDER";

    /**
     * 支付中心订单状态不允许操作错误码（并发支付完成与关单竞态）
     */
    public static final int PAY_STATE_NOT_ALLOWED_CODE = 126010;

    private final ExtMallOrderMapper orderMapper;
    private final ExtMallOrderItemMapper orderItemMapper;
    private final ExtMallSkuMapper skuMapper;
    private final ExtMallSpuMapper spuMapper;
    private final ObjectProvider<PayGatewayService> payGatewayServiceProvider;
    private final MallLockSupport lockSupport;
    private final SolidExtMallProperties properties;
    private final Environment environment;
    private final TransactionTemplate transactionTemplate;

    /**
     * 判断当前运行时是否已装配可用支付网关实现。
     *
     * @return 可用返回 {@code true}
     */
    public boolean isPayAvailable() {
        PayGatewayService gateway = payGatewayServiceProvider != null
                ? payGatewayServiceProvider.getIfAvailable()
                : null;
        return gateway != null && gateway.isAvailable();
    }

    /**
     * 判断当前环境是否允许发起模拟支付（受 {@code mock-pay-enabled} 与生产硬熔断双保护）。
     *
     * @return 允许返回 {@code true}
     */
    public boolean isMockPayAllowed() {
        if (properties == null || !properties.isMockPayEnabled()) {
            return false;
        }
        return !ExtMallStartupAndProdGuard.isProdProfileActive(environment) || properties.isAllowMockInProd();
    }

    /**
     * 查询目标租户当前可用且已启用的支付渠道编码集合（与实际下单 {@code payMerchantCode} 路由同源）。
     *
     * @param tenantId 目标租户主键
     * @return 可用支付渠道编码列表（无可用渠道时返回空不可变列表）
     */
    public List<String> listAvailablePayChannels(long tenantId) {
        PayGatewayService gateway = payGatewayServiceProvider != null
                ? payGatewayServiceProvider.getIfAvailable()
                : null;
        if (gateway == null || !gateway.isAvailable()) {
            return List.of();
        }
        String merchantCode = properties != null && StringUtils.hasText(properties.getPayMerchantCode())
                ? properties.getPayMerchantCode().trim()
                : null;
        List<PayChannelType> channels = gateway.listAvailableChannels(tenantId, merchantCode);
        if (CollectionUtils.isEmpty(channels)) {
            return List.of();
        }
        boolean forbidMock = ExtMallStartupAndProdGuard.isProdProfileActive(environment)
                && (properties == null || !properties.isAllowMockInProd());
        Set<String> deduplicated = new LinkedHashSet<>(channels.size());
        for (PayChannelType channel : channels) {
            if (channel == null || (forbidMock && channel == PayChannelType.MOCK)) {
                continue;
            }
            deduplicated.add(channel.name());
        }
        return deduplicated.isEmpty() ? List.of() : List.copyOf(new ArrayList<>(deduplicated));
    }

    /**
     * 获取当前可用支付网关实例，不可用时抛 {@code 128027}。
     *
     * @return 可用的 {@link PayGatewayService}
     */
    public PayGatewayService requirePayGateway() {
        PayGatewayService gateway = payGatewayServiceProvider != null
                ? payGatewayServiceProvider.getIfAvailable()
                : null;
        if (gateway == null || !gateway.isAvailable()) {
            throw new BusinessException(ExtMallResultCode.PAY_SERVICE_UNAVAILABLE);
        }
        return gateway;
    }

    /**
     * 读写侧惰性过期检查：若订单处于 {@code PENDING_PAY} 且已过 {@code expireTime} 则触发先查后关。
     *
     * @param tenantId 所属租户主键
     * @param orderNo  商城订单号
     * @return 若实际执行了关单返回 {@code true}
     */
    public boolean lazyExpireIfNeeded(long tenantId, String orderNo) {
        ExtMallOrder order = TenantContextHolder.runWithTenant(tenantId, () -> orderMapper.selectOne(
                Wrappers.<ExtMallOrder>lambdaQuery()
                        .eq(ExtMallOrder::getTenantId, tenantId)
                        .eq(ExtMallOrder::getOrderNo, orderNo)
        ));
        if (order == null
                || !MallOrderStatus.PENDING_PAY.getCode().equals(order.getStatus())
                || order.getExpireTime() == null
                || LocalDateTime.now().isBefore(order.getExpireTime())) {
            return false;
        }
        return closePendingOrderWithQueryFirst(tenantId, orderNo, "支付超时自动关闭", false);
    }

    /**
     * 在单订单互斥锁保护下严格执行“先查后关”防 {@code 126010} 算法并 CAS 关单回补库存。
     *
     * @param tenantId           所属租户主键
     * @param orderNo            商城订单号
     * @param closeReason        关单原因
     * @param throwIfAlreadyPaid 若在关单前查到实际已支付，补单后是否抛出 {@code 128022}
     * @return 实际完成关单回库返回 {@code true}
     */
    public boolean closePendingOrderWithQueryFirst(
            long tenantId,
            String orderNo,
            String closeReason,
            boolean throwIfAlreadyPaid
    ) {
        return lockSupport.executeWithOrderLock(orderNo, () ->
                closePendingOrderWithinLock(tenantId, orderNo, closeReason, throwIfAlreadyPaid)
        );
    }

    /**
     * 在调用方已持有订单互斥锁前提下执行“先查后关”（供换渠道关旧支付单复用）。
     *
     * @param tenantId           所属租户主键
     * @param payOrderNo         待核查关闭的支付单号
     * @param bizOrderNo         商城订单号
     * @param reason             关单原因
     * @return 确认未支付（可安全关单或切换新渠道）返回 {@code true}；若已实付补单则返回 {@code false}
     */
    public boolean queryAndClosePayOrderSafely(
            long tenantId,
            String payOrderNo,
            String bizOrderNo,
            String reason
    ) {
        if (!StringUtils.hasText(payOrderNo) || !isPayAvailable()) {
            return true;
        }
        PayGatewayService gateway = payGatewayServiceProvider.getIfAvailable();
        if (gateway == null || !gateway.isAvailable()) {
            return true;
        }
        PayOrderDetailResult detail = gateway.queryOrder(new PayOrderQueryCommand(tenantId, payOrderNo, true));
        if (detail != null && detail.available()) {
            if (detail.status() == PayOrderState.SUCCESS) {
                markOrderPaid(tenantId, bizOrderNo, detail.payOrderNo(), detail.channel(), detail.payTime());
                return false;
            }
            if (detail.status() == PayOrderState.CLOSED || detail.status() == PayOrderState.EXPIRED) {
                return true;
            }
        }
        try {
            gateway.closeOrder(new PayOrderCloseCommand(tenantId, payOrderNo, reason));
            return true;
        } catch (BusinessException ex) {
            if (ex.getCode() != null && ex.getCode() == PAY_STATE_NOT_ALLOWED_CODE) {
                PayOrderDetailResult recheck = gateway.queryOrder(new PayOrderQueryCommand(tenantId, payOrderNo, true));
                if (recheck != null && recheck.available() && recheck.status() == PayOrderState.SUCCESS) {
                    markOrderPaid(tenantId, bizOrderNo, recheck.payOrderNo(), recheck.channel(), recheck.payTime());
                    return false;
                }
                return true;
            }
            throw ex;
        }
    }

    /**
     * 幂等推进订单至 {@code PENDING_SHIP} 并累加 SPU/SKU 净销量；若订单已 {@code CLOSED} 则标记迟到支付异常。
     *
     * @param tenantId   所属租户主键
     * @param orderNo    商城订单号
     * @param payOrderNo 支付中心单号
     * @param channel    支付渠道
     * @param payTime    支付成功时间
     */
    public void markOrderPaid(
            long tenantId,
            String orderNo,
            String payOrderNo,
            PayChannelType channel,
            LocalDateTime payTime
    ) {
        LocalDateTime effectivePayTime = payTime != null ? payTime : LocalDateTime.now();
        String channelCode = channel != null ? channel.name() : null;
        executeInTransaction(() -> TenantContextHolder.runWithTenant(tenantId, () -> {
            ExtMallOrder order = orderMapper.selectOne(
                    Wrappers.<ExtMallOrder>lambdaQuery()
                            .eq(ExtMallOrder::getTenantId, tenantId)
                            .eq(ExtMallOrder::getOrderNo, orderNo)
            );
            if (order == null) {
                log.warn("收到未知商城订单的支付成功通知: tenantId={}, orderNo={}, payOrderNo={}",
                        tenantId, orderNo, payOrderNo);
                return null;
            }
            if (MallOrderStatus.PENDING_PAY.getCode().equals(order.getStatus())) {
                int updated = orderMapper.update(
                        null,
                        Wrappers.<ExtMallOrder>lambdaUpdate()
                                .eq(ExtMallOrder::getTenantId, tenantId)
                                .eq(ExtMallOrder::getId, order.getId())
                                .eq(ExtMallOrder::getStatus, MallOrderStatus.PENDING_PAY.getCode())
                                .set(ExtMallOrder::getStatus, MallOrderStatus.PENDING_SHIP.getCode())
                                .set(ExtMallOrder::getPayOrderNo, payOrderNo)
                                .set(ExtMallOrder::getPayChannel, channelCode)
                                .set(ExtMallOrder::getPayTime, effectivePayTime)
                );
                if (updated > 0) {
                    incrementSalesForOrder(tenantId, order.getId());
                }
                return null;
            }
            if (MallOrderStatus.CLOSED.getCode().equals(order.getStatus())) {
                // 极端迟到支付异常：绝不静默自动出账退款，仅置异常标记并打印高优告警交运营人工核退
                orderMapper.update(
                        null,
                        Wrappers.<ExtMallOrder>lambdaUpdate()
                                .eq(ExtMallOrder::getTenantId, tenantId)
                                .eq(ExtMallOrder::getId, order.getId())
                                .set(ExtMallOrder::getPayAnomaly, 1)
                                .set(ExtMallOrder::getPayOrderNo, payOrderNo)
                                .set(ExtMallOrder::getPayChannel, channelCode)
                                .set(ExtMallOrder::getPayTime, effectivePayTime)
                );
                log.error("商城订单已关闭但收到迟到支付成功通知，已标记 pay_anomaly=1 待人工核退: "
                                + "tenantId={}, orderNo={}, payOrderNo={}, channel={}",
                        tenantId, orderNo, payOrderNo, channelCode);
            }
            // PENDING_SHIP / SHIPPED / COMPLETED 均幂等忽略
            return null;
        }));
    }

    /**
     * 安全处理支付中心 {@code PayClosedEvent(EXPIRED)} 过期事件：
     * 仅当匹配当前 {@code pay_order_no}、主单仍为 {@code PENDING_PAY} 且已过 {@code expire_time} 时关单回库。
     *
     * @param tenantId   所属租户主键
     * @param orderNo    商城订单号
     * @param payOrderNo 关闭的支付单号
     * @param closeTime  关闭时间
     */
    public void handlePayExpiredCloseEvent(
            long tenantId,
            String orderNo,
            String payOrderNo,
            LocalDateTime closeTime
    ) {
        lockSupport.executeWithOrderLock(orderNo, () -> executeInTransaction(() ->
                TenantContextHolder.runWithTenant(tenantId, () -> {
                    ExtMallOrder order = orderMapper.selectOne(
                            Wrappers.<ExtMallOrder>lambdaQuery()
                                    .eq(ExtMallOrder::getTenantId, tenantId)
                                    .eq(ExtMallOrder::getOrderNo, orderNo)
                    );
                    if (order == null
                            || !MallOrderStatus.PENDING_PAY.getCode().equals(order.getStatus())
                            || !Objects.equals(order.getPayOrderNo(), payOrderNo)
                            || order.getExpireTime() == null
                            || LocalDateTime.now().isBefore(order.getExpireTime())) {
                        return null;
                    }
                    casCloseAndRestoreStock(
                            tenantId,
                            order.getId(),
                            closeTime != null ? closeTime : LocalDateTime.now(),
                            "支付超时自动关闭"
                    );
                    return null;
                })
        ));
    }

    private boolean closePendingOrderWithinLock(
            long tenantId,
            String orderNo,
            String closeReason,
            boolean throwIfAlreadyPaid
    ) {
        ExtMallOrder order = TenantContextHolder.runWithTenant(tenantId, () -> orderMapper.selectOne(
                Wrappers.<ExtMallOrder>lambdaQuery()
                        .eq(ExtMallOrder::getTenantId, tenantId)
                        .eq(ExtMallOrder::getOrderNo, orderNo)
        ));
        if (order == null || !MallOrderStatus.PENDING_PAY.getCode().equals(order.getStatus())) {
            return false;
        }
        boolean safeToClose = queryAndClosePayOrderSafely(tenantId, order.getPayOrderNo(), orderNo, closeReason);
        if (!safeToClose) {
            if (throwIfAlreadyPaid) {
                throw new BusinessException(ExtMallResultCode.ORDER_STATE_NOT_ALLOWED, "订单已支付成功，无法取消");
            }
            return false;
        }
        return Boolean.TRUE.equals(executeInTransaction(() -> TenantContextHolder.runWithTenant(tenantId, () ->
                casCloseAndRestoreStock(tenantId, order.getId(), LocalDateTime.now(), closeReason)
        )));
    }

    private boolean casCloseAndRestoreStock(
            long tenantId,
            Long orderId,
            LocalDateTime closeTime,
            String closeReason
    ) {
        int updated = orderMapper.update(
                null,
                Wrappers.<ExtMallOrder>lambdaUpdate()
                        .eq(ExtMallOrder::getTenantId, tenantId)
                        .eq(ExtMallOrder::getId, orderId)
                        .eq(ExtMallOrder::getStatus, MallOrderStatus.PENDING_PAY.getCode())
                        .set(ExtMallOrder::getStatus, MallOrderStatus.CLOSED.getCode())
                        .set(ExtMallOrder::getCloseTime, closeTime)
                        .set(ExtMallOrder::getCloseReason, closeReason)
        );
        if (updated <= 0) {
            return false;
        }
        restoreStockForOrder(tenantId, orderId);
        return true;
    }

    /**
     * 按 {@code skuId} 升序原子回补订单明细对应库存（防死锁）。
     *
     * @param tenantId 所属租户主键
     * @param orderId  商城订单主键
     */
    public void restoreStockForOrder(long tenantId, Long orderId) {
        List<ExtMallOrderItem> items = loadOrderItemsSortedBySkuId(tenantId, orderId);
        for (ExtMallOrderItem item : items) {
            skuMapper.restoreStockAtomically(tenantId, item.getSkuId(), item.getQty());
        }
    }

    /**
     * 支付成功后按 {@code skuId} 升序累加 SKU 净已售并聚合累加 SPU 净销量。
     *
     * @param tenantId 所属租户主键
     * @param orderId  商城订单主键
     */
    public void incrementSalesForOrder(long tenantId, Long orderId) {
        List<ExtMallOrderItem> items = loadOrderItemsSortedBySkuId(tenantId, orderId);
        Map<Long, Integer> spuQtyMap = new LinkedHashMap<>();
        for (ExtMallOrderItem item : items) {
            skuMapper.incrementSoldCount(tenantId, item.getSkuId(), item.getQty());
            spuQtyMap.merge(item.getSpuId(), item.getQty(), Integer::sum);
        }
        for (Map.Entry<Long, Integer> entry : spuQtyMap.entrySet()) {
            spuMapper.incrementSalesCount(tenantId, entry.getKey(), entry.getValue());
        }
    }

    private List<ExtMallOrderItem> loadOrderItemsSortedBySkuId(long tenantId, Long orderId) {
        List<ExtMallOrderItem> items = orderItemMapper.selectList(
                Wrappers.<ExtMallOrderItem>lambdaQuery()
                        .eq(ExtMallOrderItem::getTenantId, tenantId)
                        .eq(ExtMallOrderItem::getOrderId, orderId)
        );
        if (CollectionUtils.isEmpty(items)) {
            return List.of();
        }
        return items.stream()
                .sorted(Comparator.comparing(ExtMallOrderItem::getSkuId, Comparator.nullsLast(Long::compareTo)))
                .toList();
    }

    private <T> T executeInTransaction(Supplier<T> action) {
        if (transactionTemplate == null) {
            return action.get();
        }
        return transactionTemplate.execute(status -> action.get());
    }
}
