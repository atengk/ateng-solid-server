package io.github.atengk.solid.ext.pay.scheduler;

import java.time.Duration;

/**
 * 支付中心定时任务分布式互斥锁接口（无 Redis 时可选退化为单节点直执行）。
 *
 * @author Ateng
 * @since 2026-12-17
 */
public interface PaySchedulerLock {

    /**
     * 尝试抢占指定键名的分布式锁。
     *
     * @param lockKey 锁键名
     * @param token   持有者随机令牌
     * @param ttl     锁最大租约
     * @return 抢占成功返回 {@code true}
     */
    boolean tryAcquire(String lockKey, String token, Duration ttl);

    /**
     * 安全释放分布式锁（仅释放当前令牌持有的锁）。
     *
     * @param lockKey 锁键名
     * @param token   持有者随机令牌
     */
    void release(String lockKey, String token);
}
