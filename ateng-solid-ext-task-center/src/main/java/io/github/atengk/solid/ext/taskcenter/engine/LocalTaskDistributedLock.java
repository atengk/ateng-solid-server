package io.github.atengk.solid.ext.taskcenter.engine;

import java.time.Duration;
import java.util.Objects;
import java.util.concurrent.ConcurrentHashMap;

/**
 * 基于 JVM 内存带租约自旋 CAS 的分布式锁本地兜底实现（仅在无 Redis 的单机/测试环境使用）。
 *
 * @author Ateng
 * @since 2026-12-15
 */
public class LocalTaskDistributedLock implements TaskDistributedLock {

    private final ConcurrentHashMap<String, LockEntry> locks = new ConcurrentHashMap<>();

    @Override
    public boolean tryAcquire(String lockKey, String token, Duration ttl) {
        if (lockKey == null || token == null || ttl == null) {
            return false;
        }
        long now = System.currentTimeMillis();
        long expireAt = now + Math.max(1L, ttl.toMillis());
        LockEntry desired = new LockEntry(token, expireAt);
        while (true) {
            LockEntry existing = locks.putIfAbsent(lockKey, desired);
            if (existing == null) {
                return true;
            }
            if (existing.expireAtMs() < now) {
                if (locks.replace(lockKey, existing, desired)) {
                    return true;
                }
                continue;
            }
            return false;
        }
    }

    @Override
    public void release(String lockKey, String token) {
        if (lockKey == null || token == null) {
            return;
        }
        LockEntry existing = locks.get(lockKey);
        if (existing != null && Objects.equals(existing.token(), token)) {
            locks.remove(lockKey, existing);
        }
    }

    private record LockEntry(String token, long expireAtMs) {
    }
}
