package io.github.atengk.solid.ext.taskcenter.scheduler;

import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import io.github.atengk.boot.core.context.TenantContextHolder;
import io.github.atengk.boot.storage.model.PrefixCleanupResult;
import io.github.atengk.boot.storage.template.StorageOperations;
import io.github.atengk.solid.common.spi.task.AsyncTaskStatus;
import io.github.atengk.solid.ext.taskcenter.engine.TaskDistributedLock;
import io.github.atengk.solid.ext.taskcenter.entity.ExtAsyncTask;
import io.github.atengk.solid.ext.taskcenter.mapper.ExtAsyncTaskMapper;
import io.github.atengk.solid.ext.taskcenter.properties.SolidExtTaskCenterProperties;
import io.github.atengk.solid.ext.taskcenter.support.TaskContextSupport;
import io.github.atengk.solid.ext.taskcenter.support.TaskObjectKeySupport;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.util.StringUtils;

import java.time.Clock;
import java.time.Duration;
import java.time.LocalDateTime;
import java.util.Collections;
import java.util.List;
import java.util.UUID;

/**
 * 异步任务中心每日低峰三级清理及 {@code B67} 前缀 TTL 兜底清扫调度器（默认 {@code 03:45}）。
 * <p>
 * 依次执行：1) 终态未清理源文件补扫删片并置 {@code source_cleaned = 1}；
 * 2) 超 {@code artifactRetentionDays} 产物删对象并置 {@code artifact_cleaned = 1}（正交不改 {@code status}）；
 * 3) 超 {@code taskRetentionDays} 台账 ANSI 两步归档删除；
 * 4) 编程式调用 {@link StorageOperations#cleanExpiredObjects} 兜底清理弃传与孤儿前缀对象。
 * </p>
 *
 * @author Ateng
 * @since 2026-12-15
 */
@Slf4j
@RequiredArgsConstructor
public class TaskCleanupScheduler {

    /**
     * Redis 分布式防重入清理锁键名
     */
    public static final String CLEANUP_LOCK_KEY = "solid:ext:task-center:cleanup-lock";

    /**
     * 单批扫描处理记录上限
     */
    public static final int BATCH_SIZE = 1000;

    /**
     * 单轮最大批次数上限防护
     */
    public static final int MAX_BATCHES = 500;

    private static final Duration LOCK_TTL = Duration.ofMinutes(30);
    private static final List<String> TERMINAL_STATUSES = List.of(
            AsyncTaskStatus.SUCCESS.name(),
            AsyncTaskStatus.PARTIAL_SUCCESS.name(),
            AsyncTaskStatus.FAILED.name(),
            AsyncTaskStatus.CANCELLED.name()
    );

    private final ExtAsyncTaskMapper taskMapper;
    private final SolidExtTaskCenterProperties properties;
    private final TaskDistributedLock distributedLock;
    private final ObjectProvider<StorageOperations> storageOperationsProvider;
    private final Clock clock;

    /**
     * 每日低峰定时任务入口（默认 {@code 03:45}）。
     */
    @Scheduled(cron = "${ateng.solid.ext.task-center.cleanup-cron:0 45 3 * * ?}")
    public void scheduledCleanup() {
        runCleanup();
    }

    /**
     * 立即执行一次完整三级物理清理与存储前缀 TTL 兜底清扫。
     *
     * @return 清理统计摘要
     */
    public CleanupSummary runCleanup() {
        if (!properties.isEnabled()) {
            return new CleanupSummary(0L, 0L, 0L, 0L, 0L, false);
        }
        String lockToken = UUID.randomUUID().toString();
        if (!distributedLock.tryAcquire(CLEANUP_LOCK_KEY, lockToken, LOCK_TTL)) {
            return new CleanupSummary(0L, 0L, 0L, 0L, 0L, false);
        }
        try {
            LocalDateTime now = LocalDateTime.now(clock.withZone(TaskContextSupport.SHANGHAI_ZONE));
            StorageOperations storage = storageOperationsProvider != null ? storageOperationsProvider.getIfAvailable() : null;
            return TenantContextHolder.runWithoutTenant(() -> {
                long cleanedSources = sweepTerminalUncleanedSources(storage, now);
                long cleanedArtifacts = cleanExpiredArtifacts(storage, now);
                long deletedTasks = archiveExpiredTaskLedgers(now.minusDays(Math.max(1, properties.getTaskRetentionDays())));
                long sweptInputOrphans = cleanPrefixOrphans(
                        storage, TaskObjectKeySupport.INPUT_PREFIX, properties.getSourceOrphanTtl());
                long sweptArtifactOrphans = cleanPrefixOrphans(
                        storage,
                        TaskObjectKeySupport.ARTIFACT_PREFIX,
                        Duration.ofDays(Math.max(1, properties.getArtifactRetentionDays()) + 1L)
                );
                if (cleanedSources > 0L || cleanedArtifacts > 0L || deletedTasks > 0L
                        || sweptInputOrphans > 0L || sweptArtifactOrphans > 0L) {
                    log.info("异步任务低峰清理完成 [cleanedSources={}, cleanedArtifacts={}, deletedTasks={}, "
                                    + "sweptInputOrphans={}, sweptArtifactOrphans={}]",
                            cleanedSources, cleanedArtifacts, deletedTasks, sweptInputOrphans, sweptArtifactOrphans);
                }
                return new CleanupSummary(
                        cleanedSources, cleanedArtifacts, deletedTasks, sweptInputOrphans, sweptArtifactOrphans, true);
            });
        } finally {
            distributedLock.release(CLEANUP_LOCK_KEY, lockToken);
        }
    }

    private long sweepTerminalUncleanedSources(StorageOperations storage, LocalDateTime now) {
        if (storage == null) {
            return 0L;
        }
        long totalCleaned = 0L;
        for (int round = 0; round < MAX_BATCHES; round++) {
            Page<ExtAsyncTask> page = taskMapper.selectPage(
                    new Page<>(1, BATCH_SIZE, false),
                    Wrappers.<ExtAsyncTask>lambdaQuery()
                            .select(ExtAsyncTask::getId, ExtAsyncTask::getSourceObjectKey)
                            .in(ExtAsyncTask::getStatus, TERMINAL_STATUSES)
                            .eq(ExtAsyncTask::getSourceCleaned, 0)
                            .orderByAsc(ExtAsyncTask::getId)
            );
            List<ExtAsyncTask> rows = page != null ? page.getRecords() : Collections.emptyList();
            if (rows == null || rows.isEmpty()) {
                break;
            }
            for (ExtAsyncTask row : rows) {
                boolean deleted = deleteQuietly(storage, row.getSourceObjectKey());
                if (deleted) {
                    int updated = taskMapper.update(
                            null,
                            Wrappers.<ExtAsyncTask>lambdaUpdate()
                                    .eq(ExtAsyncTask::getId, row.getId())
                                    .eq(ExtAsyncTask::getSourceCleaned, 0)
                                    .set(ExtAsyncTask::getSourceCleaned, 1)
                                    .set(ExtAsyncTask::getUpdateTime, now)
                    );
                    if (updated > 0) {
                        totalCleaned++;
                    }
                }
            }
            if (rows.size() < BATCH_SIZE) {
                break;
            }
        }
        return totalCleaned;
    }

    private long cleanExpiredArtifacts(StorageOperations storage, LocalDateTime now) {
        if (storage == null) {
            return 0L;
        }
        long totalCleaned = 0L;
        for (int round = 0; round < MAX_BATCHES; round++) {
            Page<ExtAsyncTask> page = taskMapper.selectPage(
                    new Page<>(1, BATCH_SIZE, false),
                    Wrappers.<ExtAsyncTask>lambdaQuery()
                            .select(ExtAsyncTask::getId, ExtAsyncTask::getArtifactObjectKey)
                            .eq(ExtAsyncTask::getArtifactCleaned, 0)
                            .isNotNull(ExtAsyncTask::getArtifactExpireTime)
                            .lt(ExtAsyncTask::getArtifactExpireTime, now)
                            .orderByAsc(ExtAsyncTask::getArtifactExpireTime)
                            .orderByAsc(ExtAsyncTask::getId)
            );
            List<ExtAsyncTask> rows = page != null ? page.getRecords() : Collections.emptyList();
            if (rows == null || rows.isEmpty()) {
                break;
            }
            for (ExtAsyncTask row : rows) {
                boolean deleted = deleteQuietly(storage, row.getArtifactObjectKey());
                if (deleted) {
                    int updated = taskMapper.update(
                            null,
                            Wrappers.<ExtAsyncTask>lambdaUpdate()
                                    .eq(ExtAsyncTask::getId, row.getId())
                                    .eq(ExtAsyncTask::getArtifactCleaned, 0)
                                    .set(ExtAsyncTask::getArtifactCleaned, 1)
                                    .set(ExtAsyncTask::getUpdateTime, now)
                    );
                    if (updated > 0) {
                        totalCleaned++;
                    }
                }
            }
            if (rows.size() < BATCH_SIZE) {
                break;
            }
        }
        return totalCleaned;
    }

    private long archiveExpiredTaskLedgers(LocalDateTime cutoff) {
        long totalDeleted = 0L;
        for (int round = 0; round < MAX_BATCHES; round++) {
            Page<ExtAsyncTask> idPage = taskMapper.selectPage(
                    new Page<>(1, BATCH_SIZE, false),
                    Wrappers.<ExtAsyncTask>lambdaQuery()
                            .select(ExtAsyncTask::getId)
                            .in(ExtAsyncTask::getStatus, TERMINAL_STATUSES)
                            .lt(ExtAsyncTask::getCreateTime, cutoff)
                            .orderByAsc(ExtAsyncTask::getCreateTime)
                            .orderByAsc(ExtAsyncTask::getId)
            );
            List<ExtAsyncTask> rows = idPage != null ? idPage.getRecords() : Collections.emptyList();
            if (rows == null || rows.isEmpty()) {
                break;
            }
            List<Long> ids = rows.stream()
                    .map(ExtAsyncTask::getId)
                    .filter(id -> id != null && id > 0L)
                    .toList();
            if (ids.isEmpty()) {
                break;
            }
            int affected = taskMapper.deleteByIds(ids);
            totalDeleted += Math.max(0, affected);
            if (rows.size() < BATCH_SIZE) {
                break;
            }
        }
        return totalDeleted;
    }

    private long cleanPrefixOrphans(StorageOperations storage, String prefix, Duration ttl) {
        if (storage == null) {
            return 0L;
        }
        try {
            PrefixCleanupResult result = storage.cleanExpiredObjects(prefix, ttl);
            return result != null ? result.getDeletedCount() : 0L;
        } catch (Exception ex) {
            log.warn("编程式清扫存储前缀孤儿对象异常: prefix={}, error={}", prefix, ex.getMessage(), ex);
            return 0L;
        }
    }

    private static boolean deleteQuietly(StorageOperations storage, String objectKey) {
        if (!StringUtils.hasText(objectKey)) {
            return true;
        }
        try {
            return storage.delete(objectKey);
        } catch (Exception ex) {
            log.warn("清理任务存储对象失败: objectKey={}, error={}", objectKey, ex.getMessage());
            return false;
        }
    }

    /**
     * 低峰清理执行统计结果。
     *
     * @param cleanedSources       补扫清理的终态源文件名目
     * @param cleanedArtifacts     过期清理的产物数量
     * @param deletedTasks         归档物理删除的历史任务台账数
     * @param sweptInputOrphans    B67 兜底清理的弃传输入文件数
     * @param sweptArtifactOrphans B67 兜底清理的过期产物孤儿文件数
     * @param lockAcquired         本节点是否获得分布式清理锁
     */
    public record CleanupSummary(
            long cleanedSources,
            long cleanedArtifacts,
            long deletedTasks,
            long sweptInputOrphans,
            long sweptArtifactOrphans,
            boolean lockAcquired
    ) {
    }
}
