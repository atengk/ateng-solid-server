package io.github.atengk.solid.ext.workflow.scheduler;

import java.time.Duration;

/**
 * 工作流扩展分布式定时任务互斥锁抽象（Redis Lua 原子锁或离线单机 CAS 兜底）。
 *
 * @author Ateng
 * @since 2026-12-15
 */
public interface WorkflowDistributedLock {

    /**
     * 非阻塞尝试抢占定时清理锁。
     *
     * @param lockKey 锁键名
     * @param token   本次持锁唯一令牌
     * @param ttl     租约时长
     * @return true 表示成功抢占
     */
    boolean tryAcquire(String lockKey, String token, Duration ttl);

    /**
     * 按令牌安全释放清理锁（仅当锁归属当前令牌时删除）。
     *
     * @param lockKey 锁键名
     * @param token   持锁唯一令牌
     */
    void release(String lockKey, String token);
}
