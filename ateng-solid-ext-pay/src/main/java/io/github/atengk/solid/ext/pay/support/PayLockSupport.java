package io.github.atengk.solid.ext.pay.support;

import io.github.atengk.boot.core.exception.BusinessException;
import io.github.atengk.boot.pay.core.lock.InMemoryPayLockManager;
import io.github.atengk.boot.pay.core.lock.PayLockManager;
import io.github.atengk.solid.ext.pay.enums.ExtPayResultCode;
import org.springframework.beans.factory.ObjectProvider;

import java.time.Duration;
import java.util.function.Supplier;

/**
 * 基于底座 {@link PayLockManager} 的有界等待互斥锁封装（未装配时自动回退内存锁）。
 *
 * @author Ateng
 * @since 2026-12-17
 */
public class PayLockSupport {

    /**
     * 默认互斥锁等待超时时间
     */
    public static final Duration DEFAULT_WAIT_TIMEOUT = Duration.ofSeconds(2);

    /**
     * 默认互斥锁租约时间
     */
    public static final Duration DEFAULT_LEASE_TIME = Duration.ofSeconds(15);

    private static final long RETRY_INTERVAL_MILLIS = 40L;

    private final ObjectProvider<PayLockManager> payLockManagerProvider;
    private final PayLockManager fallbackLockManager = new InMemoryPayLockManager();

    public PayLockSupport(ObjectProvider<PayLockManager> payLockManagerProvider) {
        this.payLockManagerProvider = payLockManagerProvider;
    }

    /**
     * 在互斥锁保护下执行回调；超过等待时长仍未获锁则抛出 {@code 126011}。
     *
     * @param lockKey     互斥锁键名
     * @param waitTimeout 最大等待时间
     * @param leaseTime   锁租约时间
     * @param action      受保护逻辑
     * @param <T>         返回值类型
     * @return 执行结果
     */
    public <T> T executeWithLock(String lockKey, Duration waitTimeout, Duration leaseTime, Supplier<T> action) {
        PayLockManager lockManager = resolveLockManager();
        long deadlineNanos = System.nanoTime() + Math.max(0L, waitTimeout.toNanos());
        boolean acquired = false;
        while (!acquired) {
            acquired = lockManager.tryLock(lockKey, leaseTime);
            if (acquired) {
                break;
            }
            if (System.nanoTime() >= deadlineNanos) {
                throw new BusinessException(ExtPayResultCode.PAY_CONCURRENT_LOCK_BUSY);
            }
            try {
                Thread.sleep(RETRY_INTERVAL_MILLIS);
            } catch (InterruptedException ex) {
                Thread.currentThread().interrupt();
                throw new BusinessException(ExtPayResultCode.PAY_CONCURRENT_LOCK_BUSY, "获取支付互斥锁时线程中断", ex);
            }
        }
        try {
            return action.get();
        } finally {
            lockManager.unlock(lockKey);
        }
    }

    /**
     * 使用默认等待时间（2s）与默认租约（15s）执行受互斥锁保护的回调。
     *
     * @param lockKey 互斥锁键名
     * @param action  受保护逻辑
     * @param <T>     返回值类型
     * @return 执行结果
     */
    public <T> T executeWithLock(String lockKey, Supplier<T> action) {
        return executeWithLock(lockKey, DEFAULT_WAIT_TIMEOUT, DEFAULT_LEASE_TIME, action);
    }

    private PayLockManager resolveLockManager() {
        PayLockManager available = payLockManagerProvider != null ? payLockManagerProvider.getIfAvailable() : null;
        return available != null ? available : fallbackLockManager;
    }
}
