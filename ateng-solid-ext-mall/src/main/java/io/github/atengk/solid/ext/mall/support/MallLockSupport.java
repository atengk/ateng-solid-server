package io.github.atengk.solid.ext.mall.support;

import io.github.atengk.boot.core.exception.BusinessException;
import io.github.atengk.solid.common.result.CommonBizResultCode;
import lombok.RequiredArgsConstructor;

import java.time.Duration;
import java.util.UUID;
import java.util.function.Supplier;

/**
 * 商城订单互斥锁有界等待执行协作者（统一锁键 {@code mall:lock:order:{orderNo}}）。
 *
 * @author Ateng
 * @since 2026-12-25
 */
@RequiredArgsConstructor
public class MallLockSupport {

    /**
     * 单订单互斥锁键前缀
     */
    public static final String ORDER_LOCK_PREFIX = "mall:lock:order:";

    /**
     * 单售后单互斥锁键前缀
     */
    public static final String AFTER_SALE_LOCK_PREFIX = "mall:lock:after-sale:";

    /**
     * 默认锁等待超时时长
     */
    public static final Duration DEFAULT_WAIT_TIMEOUT = Duration.ofSeconds(5);

    /**
     * 默认锁自动租约时长
     */
    public static final Duration DEFAULT_LEASE_TIME = Duration.ofSeconds(30);

    private static final long RETRY_INTERVAL_MS = 40L;

    private final MallDistributedLock distributedLock;

    /**
     * 在单笔订单互斥锁下执行临界操作。
     *
     * @param orderNo 商城订单号
     * @param action  受保护业务动作
     * @param <T>     返回值类型
     * @return 动作执行结果
     */
    public <T> T executeWithOrderLock(String orderNo, Supplier<T> action) {
        return executeWithLock(ORDER_LOCK_PREFIX + orderNo, DEFAULT_WAIT_TIMEOUT, DEFAULT_LEASE_TIME, action);
    }

    /**
     * 在单笔售后单互斥锁下执行临界操作。
     *
     * @param afterSaleNo 售后单号
     * @param action      受保护业务动作
     * @param <T>         返回值类型
     * @return 动作执行结果
     */
    public <T> T executeWithAfterSaleLock(String afterSaleNo, Supplier<T> action) {
        return executeWithLock(AFTER_SALE_LOCK_PREFIX + afterSaleNo, DEFAULT_WAIT_TIMEOUT, DEFAULT_LEASE_TIME, action);
    }

    /**
     * 单次非阻塞抢占调度器互斥锁并在完成后释放（多节点定时扫表防重入）。
     *
     * @param lockKey 调度锁键
     * @param ttl     锁自动租约时长
     * @param action  调度执行动作
     * @return 本节点抢锁成功并执行返回 {@code true}
     */
    public boolean tryExecuteWithSchedulerLock(String lockKey, Duration ttl, Runnable action) {
        String token = UUID.randomUUID().toString();
        if (!distributedLock.tryAcquire(lockKey, token, ttl)) {
            return false;
        }
        try {
            action.run();
            return true;
        } finally {
            distributedLock.release(lockKey, token);
        }
    }

    /**
     * 在指定锁键的有界等待互斥保护下执行临界操作。
     *
     * @param lockKey     锁键
     * @param waitTimeout 最大等待时长
     * @param leaseTime   锁租约时长
     * @param action      受保护业务动作
     * @param <T>         返回值类型
     * @return 动作执行结果
     */
    public <T> T executeWithLock(String lockKey, Duration waitTimeout, Duration leaseTime, Supplier<T> action) {
        String token = UUID.randomUUID().toString();
        long deadline = System.currentTimeMillis() + Math.max(0L, waitTimeout.toMillis());
        boolean acquired = false;
        while (true) {
            if (distributedLock.tryAcquire(lockKey, token, leaseTime)) {
                acquired = true;
                break;
            }
            if (System.currentTimeMillis() >= deadline) {
                break;
            }
            try {
                Thread.sleep(RETRY_INTERVAL_MS);
            } catch (InterruptedException ex) {
                Thread.currentThread().interrupt();
                throw new BusinessException(CommonBizResultCode.PARAM_INVALID, "等待订单锁被中断，请稍后重试");
            }
        }
        if (!acquired) {
            throw new BusinessException(CommonBizResultCode.PARAM_INVALID, "当前订单正在处理中，请稍后重试");
        }
        try {
            return action.get();
        } finally {
            distributedLock.release(lockKey, token);
        }
    }
}
