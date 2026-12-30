package io.github.atengk.solid.ext.taskcenter.scheduler;

import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import io.github.atengk.boot.core.context.TenantContextHolder;
import io.github.atengk.solid.common.spi.task.AsyncTaskFinishedEvent;
import io.github.atengk.solid.common.spi.task.AsyncTaskStatus;
import io.github.atengk.solid.common.spi.task.AsyncTaskType;
import io.github.atengk.solid.ext.taskcenter.engine.AsyncTaskExecutionEngine;
import io.github.atengk.solid.ext.taskcenter.engine.TaskDistributedLock;
import io.github.atengk.solid.ext.taskcenter.engine.TaskProgressStore;
import io.github.atengk.solid.ext.taskcenter.entity.ExtAsyncTask;
import io.github.atengk.solid.ext.taskcenter.mapper.ExtAsyncTaskMapper;
import io.github.atengk.solid.ext.taskcenter.properties.SolidExtTaskCenterProperties;
import io.github.atengk.solid.ext.taskcenter.support.TaskContextSupport;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;

import java.time.Clock;
import java.time.Duration;
import java.time.LocalDateTime;
import java.util.List;
import java.util.UUID;

/**
 * 异步任务租约失联与排队滞留两类孤儿任务自愈调度器（默认每 2 分钟分布式单点扫描）。
 * <p>
 * 同时收敛：① {@code status = 'RUNNING' AND lease_expire_time < now}；
 * ② {@code status = 'PENDING' AND create_time < now - pendingTimeout}。
 * </p>
 *
 * @author Ateng
 * @since 2026-12-15
 */
@Slf4j
@RequiredArgsConstructor
public class TaskOrphanRecoveryScheduler {

    /**
     * Redis 分布式防重入锁键名
     */
    public static final String ORPHAN_SCAN_LOCK_KEY = "solid:ext:task-center:orphan-scan-lock";

    private static final int BATCH_SIZE = 200;
    private static final Duration LOCK_TTL = Duration.ofSeconds(90);

    private final ExtAsyncTaskMapper taskMapper;
    private final SolidExtTaskCenterProperties properties;
    private final TaskDistributedLock distributedLock;
    private final TaskProgressStore progressStore;
    private final AsyncTaskExecutionEngine executionEngine;
    private final Clock clock;

    /**
     * 定时触发两类孤儿任务自愈扫描（由 {@code ExtTaskCenterAutoConfiguration} 通过 {@code SchedulingConfigurer} 按
     * {@code ateng.solid.ext.task-center.orphan-scan-interval} 固定延迟驱动）。
     */
    public void scheduledRecoverOrphans() {
        recoverOrphans();
    }

    /**
     * 立即执行一次分布式单点扫描并收敛超租约 RUNNING 与超期滞留 PENDING 孤儿任务。
     *
     * @return 自愈统计结果
     */
    public OrphanRecoverySummary recoverOrphans() {
        if (!properties.isEnabled()) {
            return new OrphanRecoverySummary(0L, 0L, false);
        }
        String lockToken = UUID.randomUUID().toString();
        if (!distributedLock.tryAcquire(ORPHAN_SCAN_LOCK_KEY, lockToken, LOCK_TTL)) {
            return new OrphanRecoverySummary(0L, 0L, false);
        }
        try {
            LocalDateTime now = LocalDateTime.now(clock.withZone(TaskContextSupport.SHANGHAI_ZONE));
            LocalDateTime pendingCutoff = now.minus(properties.getPendingTimeout());
            return TenantContextHolder.runWithoutTenant(() -> {
                long recoveredRunning = recoverExpiredRunningTasks(now);
                long recoveredPending = recoverStalePendingTasks(now, pendingCutoff);
                if (recoveredRunning > 0L || recoveredPending > 0L) {
                    log.warn("异步任务两类孤儿自愈完成 [recoveredRunning={}, recoveredPending={}]",
                            recoveredRunning, recoveredPending);
                }
                return new OrphanRecoverySummary(recoveredRunning, recoveredPending, true);
            });
        } finally {
            distributedLock.release(ORPHAN_SCAN_LOCK_KEY, lockToken);
        }
    }

    private long recoverExpiredRunningTasks(LocalDateTime now) {
        Page<ExtAsyncTask> stalePage = taskMapper.selectPage(
                new Page<>(1, BATCH_SIZE, false),
                Wrappers.<ExtAsyncTask>lambdaQuery()
                        .eq(ExtAsyncTask::getStatus, AsyncTaskStatus.RUNNING.name())
                        .lt(ExtAsyncTask::getLeaseExpireTime, now)
                        .orderByAsc(ExtAsyncTask::getLeaseExpireTime)
        );
        List<ExtAsyncTask> staleRunning = stalePage != null ? stalePage.getRecords() : List.of();
        if (staleRunning == null || staleRunning.isEmpty()) {
            return 0L;
        }
        long recovered = 0L;
        String errorMessage = "任务执行节点租约超时失联";
        for (ExtAsyncTask task : staleRunning) {
            boolean sourceCleaned = executionEngine.deleteSourceObjectQuietly(task.getSourceObjectKey());
            int affected = taskMapper.update(
                    null,
                    Wrappers.<ExtAsyncTask>lambdaUpdate()
                            .eq(ExtAsyncTask::getId, task.getId())
                            .eq(ExtAsyncTask::getStatus, AsyncTaskStatus.RUNNING.name())
                            .lt(ExtAsyncTask::getLeaseExpireTime, now)
                            .set(ExtAsyncTask::getStatus, AsyncTaskStatus.FAILED.name())
                            .set(ExtAsyncTask::getErrorMessage, errorMessage)
                            .set(ExtAsyncTask::getStageMessage, errorMessage)
                            .set(ExtAsyncTask::getSourceCleaned, sourceCleaned ? 1 : 0)
                            .set(ExtAsyncTask::getLeaseExpireTime, null)
                            .set(ExtAsyncTask::getFinishedAt, now)
                            .set(ExtAsyncTask::getUpdateTime, now)
            );
            if (affected > 0) {
                progressStore.evict(task.getId());
                publishRecoveryFinishedEvent(task, errorMessage, now);
                recovered++;
            }
        }
        return recovered;
    }

    private long recoverStalePendingTasks(LocalDateTime now, LocalDateTime pendingCutoff) {
        Page<ExtAsyncTask> stalePage = taskMapper.selectPage(
                new Page<>(1, BATCH_SIZE, false),
                Wrappers.<ExtAsyncTask>lambdaQuery()
                        .eq(ExtAsyncTask::getStatus, AsyncTaskStatus.PENDING.name())
                        .lt(ExtAsyncTask::getCreateTime, pendingCutoff)
                        .orderByAsc(ExtAsyncTask::getCreateTime)
        );
        List<ExtAsyncTask> stalePending = stalePage != null ? stalePage.getRecords() : List.of();
        if (stalePending == null || stalePending.isEmpty()) {
            return 0L;
        }
        long recovered = 0L;
        String errorMessage = "任务排队等待执行超时";
        for (ExtAsyncTask task : stalePending) {
            boolean sourceCleaned = executionEngine.deleteSourceObjectQuietly(task.getSourceObjectKey());
            int affected = taskMapper.update(
                    null,
                    Wrappers.<ExtAsyncTask>lambdaUpdate()
                            .eq(ExtAsyncTask::getId, task.getId())
                            .eq(ExtAsyncTask::getStatus, AsyncTaskStatus.PENDING.name())
                            .lt(ExtAsyncTask::getCreateTime, pendingCutoff)
                            .set(ExtAsyncTask::getStatus, AsyncTaskStatus.FAILED.name())
                            .set(ExtAsyncTask::getErrorMessage, errorMessage)
                            .set(ExtAsyncTask::getStageMessage, errorMessage)
                            .set(ExtAsyncTask::getSourceCleaned, sourceCleaned ? 1 : 0)
                            .set(ExtAsyncTask::getFinishedAt, now)
                            .set(ExtAsyncTask::getUpdateTime, now)
            );
            if (affected > 0) {
                progressStore.evict(task.getId());
                publishRecoveryFinishedEvent(task, errorMessage, now);
                recovered++;
            }
        }
        return recovered;
    }

    private void publishRecoveryFinishedEvent(ExtAsyncTask task, String errorMessage, LocalDateTime now) {
        executionEngine.publishFinishedEventSafely(AsyncTaskFinishedEvent.builder()
                .tenantId(task.getTenantId())
                .operatorOwnerTenantId(task.getOperatorOwnerTenantId())
                .traceId(task.getTraceId())
                .taskId(task.getId())
                .operatorUserId(task.getOperatorUserId())
                .taskCode(task.getTaskCode())
                .taskName(task.getTaskName())
                .taskType(AsyncTaskType.valueOf(task.getTaskType()))
                .finalStatus(AsyncTaskStatus.FAILED)
                .totalCount(task.getTotalCount() != null ? task.getTotalCount() : 0L)
                .successCount(task.getSuccessCount() != null ? task.getSuccessCount() : 0L)
                .failCount(task.getFailCount() != null ? task.getFailCount() : 0L)
                .hasArtifact(false)
                .errorMessage(errorMessage)
                .finishedAt(now)
                .build());
    }

    /**
     * 两类孤儿自愈单轮扫描摘要。
     *
     * @param recoveredRunning 超租约收敛条数
     * @param recoveredPending 排队超时收敛条数
     * @param lockAcquired     本节点是否获得分布式锁执行权
     */
    public record OrphanRecoverySummary(long recoveredRunning, long recoveredPending, boolean lockAcquired) {
    }
}
