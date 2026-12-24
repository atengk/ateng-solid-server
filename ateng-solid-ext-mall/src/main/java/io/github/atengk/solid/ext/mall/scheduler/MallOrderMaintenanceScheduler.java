package io.github.atengk.solid.ext.mall.scheduler;

import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import io.github.atengk.boot.core.context.TenantContextHolder;
import io.github.atengk.solid.ext.mall.entity.ExtMallAfterSale;
import io.github.atengk.solid.ext.mall.entity.ExtMallOrder;
import io.github.atengk.solid.ext.mall.enums.MallAfterSaleStatus;
import io.github.atengk.solid.ext.mall.enums.MallOrderAfterSaleStatus;
import io.github.atengk.solid.ext.mall.enums.MallOrderStatus;
import io.github.atengk.solid.ext.mall.mapper.ExtMallAfterSaleMapper;
import io.github.atengk.solid.ext.mall.mapper.ExtMallOrderMapper;
import io.github.atengk.solid.ext.mall.properties.SolidExtMallProperties;
import io.github.atengk.solid.ext.mall.service.MallAfterSaleLifecycleService;
import io.github.atengk.solid.ext.mall.service.MallOrderLifecycleService;
import io.github.atengk.solid.ext.mall.support.MallLockSupport;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.util.CollectionUtils;

import java.time.Clock;
import java.time.Duration;
import java.time.LocalDateTime;
import java.util.List;

/**
 * 商城三合一 {@code 60s} 双层锁维护扫表调度器（无 {@code COUNT} 分批扫描，支持注入可拨动 {@link Clock}）：
 * <ol>
 *     <li>超期未支付订单先查后关与补单；</li>
 *     <li>处于 {@code REFUNDING} 超过宽限秒数的售后单主动查单同步终态或失败回退重试；</li>
 *     <li>发货满期且无在途售后的订单自动 CAS 确认收货。</li>
 * </ol>
 *
 * @author Ateng
 * @since 2026-12-25
 */
@Slf4j
@RequiredArgsConstructor
public class MallOrderMaintenanceScheduler {

    /**
     * 维护扫表调度器分布式锁键
     */
    public static final String SCHEDULER_LOCK_KEY = "mall:lock:scheduler:maintenance";

    private static final Duration SCHEDULER_LOCK_TTL = Duration.ofSeconds(55);

    private final ExtMallOrderMapper orderMapper;
    private final ExtMallAfterSaleMapper afterSaleMapper;
    private final MallOrderLifecycleService orderLifecycleService;
    private final MallAfterSaleLifecycleService afterSaleLifecycleService;
    private final MallLockSupport lockSupport;
    private final SolidExtMallProperties properties;
    private final Clock clock;

    /**
     * 定时触发三合一扫表维护任务（默认每 60 秒执行一次，可通过配置关闭）。
     */
    @Scheduled(fixedDelayString = "${ateng.solid.ext.mall.scheduler.fixed-delay-ms:60000}")
    public void scheduledMaintenance() {
        if (properties == null || properties.getScheduler() == null || !properties.getScheduler().isEnabled()) {
            return;
        }
        runMaintenanceOnce();
    }

    /**
     * 在调度器分布式锁保护下执行单轮三合一扫表维护任务（供调度与离线测试直调）。
     *
     * @return 本节点成功抢占调度锁并完成执行返回 {@code true}
     */
    public boolean runMaintenanceOnce() {
        return lockSupport.tryExecuteWithSchedulerLock(SCHEDULER_LOCK_KEY, SCHEDULER_LOCK_TTL, () -> {
            scanExpiredPendingOrders();
            scanRefundingAfterSales();
            scanAutoReceiveOrders();
        });
    }

    /**
     * 扫描并先查后关超期未支付订单。
     *
     * @return 本轮扫描处理条数
     */
    public int scanExpiredPendingOrders() {
        int batchSize = resolveBatchSize();
        LocalDateTime now = LocalDateTime.now(resolveClock());
        List<ExtMallOrder> expired = TenantContextHolder.runWithoutTenant(() -> orderMapper.selectPage(
                new Page<>(1, batchSize, false),
                Wrappers.<ExtMallOrder>lambdaQuery()
                        .eq(ExtMallOrder::getStatus, MallOrderStatus.PENDING_PAY.getCode())
                        .le(ExtMallOrder::getExpireTime, now)
                        .orderByAsc(ExtMallOrder::getExpireTime)
                        .orderByAsc(ExtMallOrder::getId)
        ).getRecords());
        if (CollectionUtils.isEmpty(expired)) {
            return 0;
        }
        int handled = 0;
        for (ExtMallOrder order : expired) {
            long tenantId = order.getTenantId() != null ? order.getTenantId() : 0L;
            try {
                orderLifecycleService.closePendingOrderWithQueryFirst(
                        tenantId, order.getOrderNo(), "支付超时自动关闭", false
                );
                handled++;
            } catch (RuntimeException ex) {
                log.warn("扫表处理超期未付订单异常: tenantId={}, orderNo={}, error={}",
                        tenantId, order.getOrderNo(), ex.getMessage());
            }
        }
        return handled;
    }

    /**
     * 扫描处于 {@code REFUNDING} 超过宽限秒数的售后单并主动查询同步终态。
     *
     * @return 本轮扫描处理条数
     */
    public int scanRefundingAfterSales() {
        int batchSize = resolveBatchSize();
        int graceSeconds = properties != null && properties.getScheduler() != null
                ? properties.getScheduler().getRefundSyncGraceSeconds()
                : 120;
        LocalDateTime threshold = LocalDateTime.now(resolveClock()).minusSeconds(graceSeconds);
        List<ExtMallAfterSale> refunding = TenantContextHolder.runWithoutTenant(() -> afterSaleMapper.selectPage(
                new Page<>(1, batchSize, false),
                Wrappers.<ExtMallAfterSale>lambdaQuery()
                        .eq(ExtMallAfterSale::getStatus, MallAfterSaleStatus.REFUNDING.getCode())
                        .isNotNull(ExtMallAfterSale::getPayRefundNo)
                        .le(ExtMallAfterSale::getUpdateTime, threshold)
                        .orderByAsc(ExtMallAfterSale::getUpdateTime)
                        .orderByAsc(ExtMallAfterSale::getId)
        ).getRecords());
        if (CollectionUtils.isEmpty(refunding)) {
            return 0;
        }
        int handled = 0;
        for (ExtMallAfterSale row : refunding) {
            long tenantId = row.getTenantId() != null ? row.getTenantId() : 0L;
            try {
                lockSupport.executeWithAfterSaleLock(row.getAfterSaleNo(), () -> {
                    afterSaleLifecycleService.syncRefundingAfterSale(tenantId, row.getId(), false);
                    return null;
                });
                handled++;
            } catch (RuntimeException ex) {
                log.warn("扫表同步 REFUNDING 售后单异常: tenantId={}, afterSaleNo={}, error={}",
                        tenantId, row.getAfterSaleNo(), ex.getMessage());
            }
        }
        return handled;
    }

    /**
     * 当 {@code auto-receive-days > 0} 时，扫描发货满期且无在途售后的订单自动 CAS 推进 {@code COMPLETED}。
     *
     * @return 本轮成功推进完成条数
     */
    public int scanAutoReceiveOrders() {
        int autoReceiveDays = properties != null ? properties.getAutoReceiveDays() : 7;
        if (autoReceiveDays <= 0) {
            return 0;
        }
        int batchSize = resolveBatchSize();
        LocalDateTime now = LocalDateTime.now(resolveClock());
        LocalDateTime shipThreshold = now.minusDays(autoReceiveDays);
        List<ExtMallOrder> candidates = TenantContextHolder.runWithoutTenant(() -> orderMapper.selectPage(
                new Page<>(1, batchSize, false),
                Wrappers.<ExtMallOrder>lambdaQuery()
                        .eq(ExtMallOrder::getStatus, MallOrderStatus.SHIPPED.getCode())
                        .eq(ExtMallOrder::getAfterSaleStatus, MallOrderAfterSaleStatus.NONE.getCode())
                        .le(ExtMallOrder::getShipTime, shipThreshold)
                        .orderByAsc(ExtMallOrder::getShipTime)
                        .orderByAsc(ExtMallOrder::getId)
        ).getRecords());
        if (CollectionUtils.isEmpty(candidates)) {
            return 0;
        }
        int completed = 0;
        for (ExtMallOrder order : candidates) {
            long tenantId = order.getTenantId() != null ? order.getTenantId() : 0L;
            try {
                Boolean updated = lockSupport.executeWithOrderLock(order.getOrderNo(), () ->
                        TenantContextHolder.runWithTenant(tenantId, () -> {
                            Long activeAfterSale = afterSaleMapper.selectCount(
                                    Wrappers.<ExtMallAfterSale>lambdaQuery()
                                            .eq(ExtMallAfterSale::getTenantId, tenantId)
                                            .eq(ExtMallAfterSale::getOrderId, order.getId())
                                            .in(ExtMallAfterSale::getStatus, MallAfterSaleStatus.ACTIVE_STATUSES)
                            );
                            if (activeAfterSale != null && activeAfterSale > 0) {
                                return false;
                            }
                            int rows = orderMapper.update(
                                    null,
                                    Wrappers.<ExtMallOrder>lambdaUpdate()
                                            .eq(ExtMallOrder::getTenantId, tenantId)
                                            .eq(ExtMallOrder::getId, order.getId())
                                            .eq(ExtMallOrder::getStatus, MallOrderStatus.SHIPPED.getCode())
                                            .eq(ExtMallOrder::getAfterSaleStatus, MallOrderAfterSaleStatus.NONE.getCode())
                                            .set(ExtMallOrder::getStatus, MallOrderStatus.COMPLETED.getCode())
                                            .set(ExtMallOrder::getReceiveTime, now)
                            );
                            return rows > 0;
                        })
                );
                if (Boolean.TRUE.equals(updated)) {
                    completed++;
                }
            } catch (RuntimeException ex) {
                log.warn("扫表自动确认收货异常: tenantId={}, orderNo={}, error={}",
                        tenantId, order.getOrderNo(), ex.getMessage());
            }
        }
        return completed;
    }

    private int resolveBatchSize() {
        return properties != null && properties.getScheduler() != null
                ? properties.getScheduler().getBatchSize()
                : 200;
    }

    private Clock resolveClock() {
        return clock != null ? clock : Clock.systemDefaultZone();
    }
}
