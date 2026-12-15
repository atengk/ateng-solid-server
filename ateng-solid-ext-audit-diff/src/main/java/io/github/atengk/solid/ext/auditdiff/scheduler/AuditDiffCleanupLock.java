package io.github.atengk.solid.ext.auditdiff.scheduler;

import java.time.Duration;

/**
 * 字段变更审计低峰清理调度分布式互斥锁抽象，支持无 Redis 环境安全退避与生产 Redis 原子防重入。
 *
 * @author Ateng
 * @since 2026-12-15
 */
public interface AuditDiffCleanupLock {

    /**
     * 尝试抢占指定键的分布式互斥锁。
     *
     * @param lockKey 锁键名
     * @param token   持有者唯一令牌
     * @param ttl     锁最大持有租约
     * @return 抢占成功返回 {@code true}
     */
    boolean tryAcquire(String lockKey, String token, Duration ttl);

    /**
     * 按持有者令牌原子校验并释放分布式互斥锁。
     *
     * @param lockKey 锁键名
     * @param token   持有者唯一令牌
     */
    void release(String lockKey, String token);
}
