package io.github.atengk.solid.ext.pay.scheduler;

import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import io.github.atengk.boot.core.context.TenantContextHolder;
import io.github.atengk.solid.common.spi.pay.PayOrderCloseResult;
import io.github.atengk.solid.common.spi.pay.PayOrderState;
import io.github.atengk.solid.ext.pay.entity.ExtPayOrder;
import io.github.atengk.solid.ext.pay.mapper.ExtPayOrderMapper;
import io.github.atengk.solid.ext.pay.properties.SolidExtPayProperties;
import io.github.atengk.solid.ext.pay.service.PayGatewayServiceImpl;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.scheduling.annotation.Scheduled;

import java.time.Clock;
import java.time.Duration;
import java.time.LocalDateTime;
import java.util.Collections;
import java.util.List;
import java.util.UUID;

/**
 * 超时未支付订单定时扫单调度器（严格执行先查后关：已实付补推进 {@code SUCCESS}，确认未付再关单置 {@code EXPIRED}）。
 *
 * @author Ateng
 * @since 2026-12-17
 */
@Slf4j
@RequiredArgsConstructor
public class PayOrderExpireScanScheduler {

    /**
     * Redis 分布式防重入锁键名
     */
    public static final String EXPIRE_SCAN_LOCK_KEY = "solid:ext:pay:expire-scan-lock";

    private static final String AUTO_EXPIRE_REASON = "订单支付超时自动关闭";
    private static final Duration LOCK_TTL = Duration.ofMinutes(10);

    private final ExtPayOrderMapper orderMapper;
    private final PayGatewayServiceImpl payGatewayService;
    private final SolidExtPayProperties properties;
    private final ObjectProvider<PaySchedulerLock> schedulerLockProvider;
    private final Clock clock;

    /**
     * 定时扫单入口（默认每 5 分钟触发一次）。
     */
    @Scheduled(cron = "${ateng.solid.ext.pay.expire-scan-cron:0 */5 * * * ?}")
    public void scheduledScan() {
        scanExpiredOrders();
    }

    /**
     * 立即执行一轮超期未支付订单扫描。
     *
     * @return 单轮扫描统计结果
     */
    public ExpireScanSummary scanExpiredOrders() {
        if (!properties.isEnabled() || !properties.isExpireScanEnabled()) {
            return new ExpireScanSummary(0, 0, 0, 0, false);
        }
        PaySchedulerLock lock = schedulerLockProvider != null ? schedulerLockProvider.getIfAvailable() : null;
        String lockToken = UUID.randomUUID().toString();
        if (lock != null && !lock.tryAcquire(EXPIRE_SCAN_LOCK_KEY, lockToken, LOCK_TTL)) {
            log.debug("未抢占到支付超时扫单分布式锁，跳过本轮执行");
            return new ExpireScanSummary(0, 0, 0, 0, false);
        }
        try {
            int batchSize = Math.min(500, Math.max(1, properties.getExpireScanBatchSize()));
            LocalDateTime now = LocalDateTime.now(clock);
            List<ExtPayOrder> expiredOrders = TenantContextHolder.runWithoutTenant(() -> {
                Page<ExtPayOrder> page = orderMapper.selectPage(
                        new Page<>(1, batchSize, false),
                        Wrappers.<ExtPayOrder>lambdaQuery()
                                .select(ExtPayOrder::getId, ExtPayOrder::getTenantId, ExtPayOrder::getPayOrderNo)
                                .eq(ExtPayOrder::getStatus, PayOrderState.WAITING.name())
                                .le(ExtPayOrder::getExpireTime, now)
                                .orderByAsc(ExtPayOrder::getExpireTime)
                                .orderByAsc(ExtPayOrder::getId)
                );
                return page != null && page.getRecords() != null ? page.getRecords() : Collections.emptyList();
            });

            int compensatedPaid = 0;
            int expiredClosed = 0;
            int failed = 0;
            for (ExtPayOrder candidate : expiredOrders) {
                if (candidate == null || candidate.getTenantId() == null || candidate.getPayOrderNo() == null) {
                    continue;
                }
                try {
                    PayOrderCloseResult result = payGatewayService.closeOrderWithTargetState(
                            candidate.getTenantId(),
                            candidate.getPayOrderNo(),
                            PayOrderState.EXPIRED,
                            AUTO_EXPIRE_REASON,
                            false
                    );
                    if (result.status() == PayOrderState.SUCCESS) {
                        compensatedPaid++;
                    } else if (result.closed() && result.status() == PayOrderState.EXPIRED) {
                        expiredClosed++;
                    }
                } catch (Exception ex) {
                    failed++;
                    log.warn("超时扫单处理失败: tenantId={}, payOrderNo={}, error={}",
                            candidate.getTenantId(), candidate.getPayOrderNo(), ex.getMessage());
                }
            }
            if (!expiredOrders.isEmpty()) {
                log.info("支付超时扫单完成 [scanned={}, compensatedPaid={}, expiredClosed={}, failed={}]",
                        expiredOrders.size(), compensatedPaid, expiredClosed, failed);
            }
            return new ExpireScanSummary(expiredOrders.size(), compensatedPaid, expiredClosed, failed, true);
        } finally {
            if (lock != null) {
                lock.release(EXPIRE_SCAN_LOCK_KEY, lockToken);
            }
        }
    }

    /**
     * 单轮超时扫单统计结果。
     *
     * @param scannedCount         扫描候选笔数
     * @param compensatedPaidCount 渠道实际已付补推进成功笔数
     * @param expiredClosedCount   确认未付关闭为 EXPIRED 笔数
     * @param failedCount          单笔处理异常笔数
     * @param lockAcquired         是否获锁执行
     */
    public record ExpireScanSummary(
            int scannedCount,
            int compensatedPaidCount,
            int expiredClosedCount,
            int failedCount,
            boolean lockAcquired
    ) {
    }
}
