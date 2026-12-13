package io.github.atengk.solid.ext.message.scheduler;

import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import io.github.atengk.boot.core.context.TenantContextHolder;
import io.github.atengk.solid.ext.message.entity.ExtMessageLog;
import io.github.atengk.solid.ext.message.mapper.ExtMessageLogMapper;
import io.github.atengk.solid.ext.message.properties.SolidExtMessageProperties;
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
 * 消息发送台账表（{@code ext_message_log}）每日低峰分批物理清理调度器。
 * <p>
 * 每天凌晨默认 {@code 03:45}（可通过 {@code ateng.solid.ext.message.log-cleanup-cron} 覆盖）抢占分布式锁后，
 * 按 {@code log-retention-days} 留存天数采用标准 ANSI 两步法（每批最多 1000 条）执行物理删除，防止长事务锁表。
 * </p>
 *
 * @author Ateng
 * @since 2026-12-13
 */
@Slf4j
@RequiredArgsConstructor
public class MessageLogCleanupScheduler {

    /**
     * Redis 分布式防重入锁键名
     */
    public static final String CLEANUP_LOCK_KEY = "solid:ext:message:log-cleanup-lock";

    /**
     * 单批物理删除主键数量上限（ANSI 两步法防大事务）
     */
    public static final int BATCH_SIZE = 1000;

    /**
     * 单次调度的最大清理批次数（上限防护）
     */
    public static final int MAX_BATCHES = 500;

    private static final Duration LOCK_TTL = Duration.ofMinutes(30);

    private final ExtMessageLogMapper extMessageLogMapper;
    private final SolidExtMessageProperties properties;
    private final ObjectProvider<MessageLogCleanupLock> cleanupLockProvider;
    private final Clock clock;

    /**
     * 每日低峰定时任务入口（默认 {@code 03:45} 触发）。
     */
    @Scheduled(cron = "${ateng.solid.ext.message.log-cleanup-cron:0 45 3 * * ?}")
    public void scheduledCleanup() {
        cleanExpiredLogs();
    }

    /**
     * 立即执行过期消息发送台账分批物理清理。
     *
     * @return 清理条数与分布式锁抢占状态摘要
     */
    public CleanupSummary cleanExpiredLogs() {
        if (!properties.isEnabled()) {
            return new CleanupSummary(0L, false);
        }
        MessageLogCleanupLock cleanupLock = cleanupLockProvider != null
                ? cleanupLockProvider.getIfAvailable()
                : null;
        String lockToken = UUID.randomUUID().toString();
        if (cleanupLock != null && !cleanupLock.tryAcquire(CLEANUP_LOCK_KEY, lockToken, LOCK_TTL)) {
            log.debug("未抢占到消息台账清理分布式锁，跳过本节点本轮清理");
            return new CleanupSummary(0L, false);
        }
        try {
            int retentionDays = Math.max(1, properties.getLogRetentionDays());
            LocalDateTime cutoff = LocalDateTime.now(clock).minusDays(retentionDays);
            return TenantContextHolder.runWithoutTenant(() -> {
                long deletedLogs = cleanExpiredLogsBefore(cutoff);
                if (deletedLogs > 0L) {
                    log.info("消息台账历史低峰物理清理完成 [cutoff={}, deletedLogs={}]", cutoff, deletedLogs);
                }
                return new CleanupSummary(deletedLogs, true);
            });
        } finally {
            if (cleanupLock != null) {
                cleanupLock.release(CLEANUP_LOCK_KEY, lockToken);
            }
        }
    }

    private long cleanExpiredLogsBefore(LocalDateTime cutoff) {
        long totalDeleted = 0L;
        for (int round = 0; round < MAX_BATCHES; round++) {
            Page<ExtMessageLog> idPage = extMessageLogMapper.selectPage(
                    new Page<>(1, BATCH_SIZE, false),
                    Wrappers.<ExtMessageLog>lambdaQuery()
                            .select(ExtMessageLog::getId)
                            .lt(ExtMessageLog::getCreateTime, cutoff)
                            .orderByAsc(ExtMessageLog::getCreateTime)
                            .orderByAsc(ExtMessageLog::getId)
            );
            List<ExtMessageLog> rows = idPage != null ? idPage.getRecords() : Collections.emptyList();
            if (rows == null || rows.isEmpty()) {
                break;
            }
            List<Long> ids = rows.stream()
                    .map(ExtMessageLog::getId)
                    .filter(id -> id != null && id > 0L)
                    .toList();
            if (ids.isEmpty()) {
                break;
            }
            int affected = extMessageLogMapper.deleteByIds(ids);
            totalDeleted += Math.max(0, affected);
            if (rows.size() < BATCH_SIZE) {
                break;
            }
        }
        return totalDeleted;
    }

    /**
     * 台账物理清理单轮执行统计结果。
     *
     * @param deletedLogs  本次物理删除的历史台账条数
     * @param lockAcquired 本节点是否获得执行权
     */
    public record CleanupSummary(long deletedLogs, boolean lockAcquired) {
    }
}
