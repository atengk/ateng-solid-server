package io.github.atengk.solid.ext.mall.support;

import java.time.Duration;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * 基于内存的商城互斥锁兜底实现（仅用于非生产无 Redis 或离线单元测试环境）。
 *
 * @author Ateng
 * @since 2026-12-25
 */
public class InMemoryMallDistributedLock implements MallDistributedLock {

    private final ConcurrentHashMap<String, LockEntry> locks = new ConcurrentHashMap<>();

    @Override
    public boolean tryAcquire(String lockKey, String token, Duration ttl) {
        long now = System.currentTimeMillis();
        long expireAt = now + Math.max(1_000L, ttl.toMillis());
        AtomicBoolean acquired = new AtomicBoolean(false);
        locks.compute(lockKey, (k, existing) -> {
            if (existing == null || existing.expireAt() <= now) {
                acquired.set(true);
                return new LockEntry(token, expireAt);
            }
            return existing;
        });
        return acquired.get();
    }

    @Override
    public void release(String lockKey, String token) {
        locks.computeIfPresent(lockKey, (k, existing) -> existing.token().equals(token) ? null : existing);
    }

    private record LockEntry(String token, long expireAt) {
    }
}
