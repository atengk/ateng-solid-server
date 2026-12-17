package io.github.atengk.solid.ext.document.scheduler;

import java.time.Duration;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * 单机无 Redis 环境下的过期感知内存防重入锁实现。
 *
 * @author Ateng
 * @since 2026-12-17
 */
public class LocalDocCleanupLock implements DocCleanupLock {

    private final ConcurrentHashMap<String, LockEntry> locks = new ConcurrentHashMap<>();

    @Override
    public boolean tryAcquire(String key, String token, Duration ttl) {
        if (key == null || token == null || ttl == null || ttl.isZero() || ttl.isNegative()) {
            return false;
        }
        long now = System.currentTimeMillis();
        long expireAt = now + ttl.toMillis();
        AtomicBoolean acquired = new AtomicBoolean(false);
        locks.compute(key, (k, current) -> {
            if (current == null || current.expireAtEpochMs() <= now) {
                acquired.set(true);
                return new LockEntry(token, expireAt);
            }
            return current;
        });
        return acquired.get();
    }

    @Override
    public void release(String key, String token) {
        if (key == null || token == null) {
            return;
        }
        locks.computeIfPresent(key, (k, current) -> current.token().equals(token) ? null : current);
    }

    private record LockEntry(String token, long expireAtEpochMs) {
    }
}
