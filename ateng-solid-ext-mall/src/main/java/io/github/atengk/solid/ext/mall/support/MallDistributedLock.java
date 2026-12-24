package io.github.atengk.solid.ext.mall.support;

import java.time.Duration;

/**
 * 商城订单与调度互斥锁抽象（Redis 优先，非生产无 Redis 自动回退内存锁）。
 *
 * @author Ateng
 * @since 2026-12-25
 */
public interface MallDistributedLock {

    /**
     * 尝试获取指定锁键。
     *
     * @param lockKey 锁键
     * @param token   持有者唯一令牌
     * @param ttl     自动过期租约时长
     * @return 获取成功返回 {@code true}
     */
    boolean tryAcquire(String lockKey, String token, Duration ttl);

    /**
     * 安全释放指定锁键（仅释放匹配当前持有者令牌的锁）。
     *
     * @param lockKey 锁键
     * @param token   持有者唯一令牌
     */
    void release(String lockKey, String token);
}
