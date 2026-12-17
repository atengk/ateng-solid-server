package io.github.atengk.solid.ext.document.scheduler;

import java.time.Duration;

/**
 * 文档中心定时清理任务互斥锁抽象接口（Redis 集群环境使用分布式实现，单机无 Redis 时降级本地内存实现）。
 *
 * @author Ateng
 * @since 2026-12-17
 */
public interface DocCleanupLock {

    /**
     * 尝试获取指定锁键的独占执行权。
     *
     * @param key   锁键名
     * @param token 当前持有者唯一令牌（用于安全释放）
     * @param ttl   锁租约过期时长
     * @return 成功获锁返回 {@code true}
     */
    boolean tryAcquire(String key, String token, Duration ttl);

    /**
     * 仅在当前令牌匹配时安全释放锁（防误删他人租约）。
     *
     * @param key   锁键名
     * @param token 当前持有者唯一令牌
     */
    void release(String key, String token);
}
