package io.github.atengk.solid.ext.pay.scheduler;

import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import io.github.atengk.boot.core.context.TenantContextHolder;
import io.github.atengk.solid.ext.pay.entity.ExtPayNotifyLog;
import io.github.atengk.solid.ext.pay.mapper.ExtPayNotifyLogMapper;
import io.github.atengk.solid.ext.pay.properties.SolidExtPayProperties;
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
 * 支付异步通知日志表（{@code ext_pay_notify_log}）每日低峰分批物理清理调度器。
 *
 * @author Ateng
 * @since 2026-12-17
 */
@Slf4j
@RequiredArgsConstructor
public class PayNotifyLogCleanupScheduler {

    /**
     * Redis 分布式防重入锁键名
     */
    public static final String CLEANUP_LOCK_KEY = "solid:ext:pay:notify-log-cleanup-lock";

    /**
     * 单轮最大清理批次数
     */
    public static final int MAX_BATCHES = 500;

    private static final Duration LOCK_TTL = Duration.ofMinutes(30);

    private final ExtPayNotifyLogMapper notifyLogMapper;
    private final SolidExtPayProperties properties;
    private final ObjectProvider<PaySchedulerLock> schedulerLockProvider;
    private final Clock clock;

    /**
     * 每日低峰定时清理入口（默认凌晨 {@code 04:05} 触发）。
     */
    @Scheduled(cron = "${ateng.solid.ext.pay.notify-log-cleanup-cron:0 5 4 * * ?}")
    public void scheduledCleanup() {
        cleanExpiredLogs();
    }

    /**
     * 立即执行过期异步回调通知日志分批物理清理（{@code notifyLogRetentionDays <= 0} 时跳过以永久保留）。
     *
     * @return 清理条数与获锁状态摘要
     */
    public CleanupSummary cleanExpiredLogs() {
        if (!properties.isEnabled() || properties.getNotifyLogRetentionDays() <= 0) {
            return new CleanupSummary(0L, false);
        }
        PaySchedulerLock lock = schedulerLockProvider != null ? schedulerLockProvider.getIfAvailable() : null;
        String lockToken = UUID.randomUUID().toString();
        if (lock != null && !lock.tryAcquire(CLEANUP_LOCK_KEY, lockToken, LOCK_TTL)) {
            log.debug("未抢占到支付通知日志清理分布式锁，跳过本轮执行");
            return new CleanupSummary(0L, false);
        }
        try {
            int retentionDays = properties.getNotifyLogRetentionDays();
            int batchSize = Math.min(2000, Math.max(1, properties.getNotifyLogCleanupBatchSize()));
            LocalDateTime cutoff = LocalDateTime.now(clock).minusDays(retentionDays);
            return TenantContextHolder.runWithoutTenant(() -> {
                long deleted = deleteBeforeCutoff(cutoff, batchSize);
                if (deleted > 0L) {
                    log.info("支付异步通知日志分批物理清理完成 [cutoff={}, deletedLogs={}]", cutoff, deleted);
                }
                return new CleanupSummary(deleted, true);
            });
        } finally {
            if (lock != null) {
                lock.release(CLEANUP_LOCK_KEY, lockToken);
            }
        }
    }

    private long deleteBeforeCutoff(LocalDateTime cutoff, int batchSize) {
        long totalDeleted = 0L;
        for (int round = 0; round < MAX_BATCHES; round++) {
            Page<ExtPayNotifyLog> idPage = notifyLogMapper.selectPage(
                    new Page<>(1, batchSize, false),
                    Wrappers.<ExtPayNotifyLog>lambdaQuery()
                            .select(ExtPayNotifyLog::getId)
                            .lt(ExtPayNotifyLog::getCreateTime, cutoff)
                            .orderByAsc(ExtPayNotifyLog::getCreateTime)
                            .orderByAsc(ExtPayNotifyLog::getId)
            );
            List<ExtPayNotifyLog> rows = idPage != null ? idPage.getRecords() : Collections.emptyList();
            if (rows == null || rows.isEmpty()) {
                break;
            }
            List<Long> ids = rows.stream()
                    .map(ExtPayNotifyLog::getId)
                    .filter(id -> id != null && id > 0L)
                    .toList();
            if (ids.isEmpty()) {
                break;
            }
            int affected = notifyLogMapper.deleteByIds(ids);
            totalDeleted += Math.max(0, affected);
            if (rows.size() < batchSize) {
                break;
            }
        }
        return totalDeleted;
    }

    /**
     * 单轮通知日志物理清理统计结果。
     *
     * @param deletedLogs  删除条数
     * @param lockAcquired 是否获锁执行
     */
    public record CleanupSummary(long deletedLogs, boolean lockAcquired) {
    }
}
