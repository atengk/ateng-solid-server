package io.github.atengk.solid.ext.taskcenter.engine;

import io.github.atengk.boot.core.exception.BusinessException;
import io.github.atengk.solid.ext.taskcenter.enums.ExtTaskCenterResultCode;
import lombok.RequiredArgsConstructor;

import java.time.Duration;
import java.util.UUID;
import java.util.function.Supplier;

/**
 * 租户级提交并发配额协同锁，确保同一工作租户下并发提交的活跃任务计数与落库呈串行原子裁决。
 *
 * @author Ateng
 * @since 2026-12-15
 */
@RequiredArgsConstructor
public class TaskConcurrencyLock {

    private static final String SUBMIT_LOCK_PREFIX = "solid:ext:task-center:submit-lock:";
    private static final Duration LOCK_TTL = Duration.ofSeconds(15);
    private static final Duration ACQUIRE_WAIT_TIMEOUT = Duration.ofSeconds(5);

    private final TaskDistributedLock distributedLock;

    /**
     * 在指定租户提交互斥锁保护下执行回调操作。
     *
     * @param tenantId 工作租户主键
     * @param action   受锁保护的同步操作
     * @param <T>      返回值类型
     * @return 回调执行结果
     */
    public <T> T executeWithTenantLock(Long tenantId, Supplier<T> action) {
        String lockKey = SUBMIT_LOCK_PREFIX + (tenantId != null ? tenantId : 0L);
        String token = UUID.randomUUID().toString();
        long deadlineNanos = System.nanoTime() + ACQUIRE_WAIT_TIMEOUT.toNanos();
        boolean acquired = distributedLock.tryAcquire(lockKey, token, LOCK_TTL);
        while (!acquired && System.nanoTime() < deadlineNanos) {
            try {
                Thread.sleep(25L);
            } catch (InterruptedException ex) {
                Thread.currentThread().interrupt();
                throw new BusinessException(
                        ExtTaskCenterResultCode.TASK_TENANT_CONCURRENCY_EXCEEDED,
                        "等待租户并发提交锁被中断"
                );
            }
            acquired = distributedLock.tryAcquire(lockKey, token, LOCK_TTL);
        }
        if (!acquired) {
            throw new BusinessException(
                    ExtTaskCenterResultCode.TASK_TENANT_CONCURRENCY_EXCEEDED,
                    "当前租户任务提交过于频繁，请稍后重试"
            );
        }
        try {
            return action.get();
        } finally {
            distributedLock.release(lockKey, token);
        }
    }
}
