package io.github.atengk.solid.ext.taskcenter.engine;

import java.time.Duration;

/**
 * 异步任务中心内部分布式互斥锁抽象（用于提交并发配额锁、孤儿自愈与低峰清理单点协调）。
 *
 * @author Ateng
 * @since 2026-12-15
 */
public interface TaskDistributedLock {

    /**
     * 尝试抢占指定分布式锁。
     *
     * @param lockKey 锁键名
     * @param token   持有者唯一令牌
     * @param ttl     锁自动过期租约
     * @return 抢占成功返回 {@code true}
     */
    boolean tryAcquire(String lockKey, String token, Duration ttl);

    /**
     * 校对令牌后释放分布式锁。
     *
     * @param lockKey 锁键名
     * @param token   持有者唯一令牌
     */
    void release(String lockKey, String token);
}
