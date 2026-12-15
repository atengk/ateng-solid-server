package io.github.atengk.solid.ext.auditdiff.scheduler;

import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import io.github.atengk.boot.core.context.TenantContextHolder;
import io.github.atengk.solid.ext.auditdiff.entity.ExtAuditDiff;
import io.github.atengk.solid.ext.auditdiff.mapper.ExtAuditDiffMapper;
import io.github.atengk.solid.ext.auditdiff.properties.SolidExtAuditDiffProperties;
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
 * 字段级变更审计表（{@code ext_audit_diff}）每日低峰分批物理清理调度器。
 * <p>
 * 默认每日凌晨 {@code 03:50} 触发（错开任务中心与消息中心的 {@code 03:45}）；
 * 当 {@code retention-days <= 0} 时直接短路进入永久保留模式，不执行任何删除或锁抢占。
 * </p>
 *
 * @author Ateng
 * @since 2026-12-15
 */
@Slf4j
@RequiredArgsConstructor
public class AuditDiffCleanupScheduler {

    /**
     * Redis 分布式防重入锁键名
     */
    public static final String CLEANUP_LOCK_KEY = "solid:ext:audit-diff:cleanup-lock";

    /**
     * 单批物理删除主键数量上限（ANSI 两步法防长事务锁表）
     */
    public static final int BATCH_SIZE = 1000;

    /**
     * 单次调度最大清理批次数护栏
     */
    public static final int MAX_BATCHES = 500;

    private static final Duration LOCK_TTL = Duration.ofMinutes(30);

    private final ExtAuditDiffMapper extAuditDiffMapper;
    private final SolidExtAuditDiffProperties properties;
    private final ObjectProvider<AuditDiffCleanupLock> cleanupLockProvider;
    private final Clock clock;

    /**
     * 每日低峰定时任务入口（默认 {@code 03:50} 触发）。
     */
    @Scheduled(cron = "${ateng.solid.ext.audit-diff.cleanup-cron:0 50 3 * * ?}")
    public void scheduledCleanup() {
        cleanExpiredRecords();
    }

    /**
     * 立即执行过期字段变更审计流水 ANSI 两步分批物理清理。
     *
     * @return 本轮清理条数与锁抢占状态摘要
     */
    public CleanupSummary cleanExpiredRecords() {
        int retentionDays = properties.getRetentionDays();
        if (!properties.isEnabled() || retentionDays <= 0) {
            return new CleanupSummary(0L, false);
        }

        AuditDiffCleanupLock cleanupLock = cleanupLockProvider != null
                ? cleanupLockProvider.getIfAvailable()
                : null;
        String lockToken = UUID.randomUUID().toString();
        if (cleanupLock != null && !cleanupLock.tryAcquire(CLEANUP_LOCK_KEY, lockToken, LOCK_TTL)) {
            log.debug("未抢占到字段变更审计清理分布式锁，跳过本节点本轮清理");
            return new CleanupSummary(0L, false);
        }

        try {
            LocalDateTime cutoff = LocalDateTime.now(clock).minusDays(retentionDays);
            return TenantContextHolder.runWithoutTenant(() -> {
                long deleted = deleteExpiredBefore(cutoff);
                if (deleted > 0L) {
                    log.info("字段变更审计历史低峰物理清理完成 [cutoff={}, deleted={}]", cutoff, deleted);
                }
                return new CleanupSummary(deleted, true);
            });
        } finally {
            if (cleanupLock != null) {
                cleanupLock.release(CLEANUP_LOCK_KEY, lockToken);
            }
        }
    }

    private long deleteExpiredBefore(LocalDateTime cutoff) {
        long totalDeleted = 0L;
        for (int round = 0; round < MAX_BATCHES; round++) {
            Page<ExtAuditDiff> idPage = extAuditDiffMapper.selectPage(
                    new Page<>(1, BATCH_SIZE, false),
                    Wrappers.<ExtAuditDiff>lambdaQuery()
                            .select(ExtAuditDiff::getId)
                            .lt(ExtAuditDiff::getOccurredAt, cutoff)
                            .orderByAsc(ExtAuditDiff::getOccurredAt)
                            .orderByAsc(ExtAuditDiff::getId)
            );
            List<ExtAuditDiff> rows = idPage != null ? idPage.getRecords() : Collections.emptyList();
            if (rows == null || rows.isEmpty()) {
                break;
            }
            List<Long> ids = rows.stream()
                    .map(ExtAuditDiff::getId)
                    .filter(id -> id != null && id > 0L)
                    .toList();
            if (ids.isEmpty()) {
                break;
            }
            int affected = extAuditDiffMapper.deleteByIds(ids);
            totalDeleted += Math.max(0, affected);
            if (rows.size() < BATCH_SIZE) {
                break;
            }
        }
        return totalDeleted;
    }

    /**
     * 单轮物理清理执行统计结果。
     *
     * @param deletedRecords 本轮物理删除的审计记录数
     * @param lockAcquired   本节点是否获得执行权
     */
    public record CleanupSummary(long deletedRecords, boolean lockAcquired) {
    }
}
