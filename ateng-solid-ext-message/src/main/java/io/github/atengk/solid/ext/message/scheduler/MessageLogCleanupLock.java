package io.github.atengk.solid.ext.message.scheduler;

import java.time.Duration;

/**
 * 消息台账低峰清理分布式互斥锁抽象（实现类按需绑定，隔离可选 Redis 依赖边界）。
 *
 * @author Ateng
 * @since 2026-12-13
 */
public interface MessageLogCleanupLock {

    /**
     * 尝试非阻塞抢占指定名称与租约时长的分布式互斥锁。
     *
     * @param lockKey 锁键名
     * @param token   当前持有者唯一令牌（用于安全解锁比对）
     * @param ttl     锁过期租约时长
     * @return 抢占成功返回 {@code true}，未抢到或底层锁故障返回 {@code false}
     */
    boolean tryAcquire(String lockKey, String token, Duration ttl);

    /**
     * 安全释放本人持有的分布式互斥锁（仅当锁值等于 {@code token} 时原子删除）。
     *
     * @param lockKey 锁键名
     * @param token   当前持有者唯一令牌
     */
    void release(String lockKey, String token);
}
