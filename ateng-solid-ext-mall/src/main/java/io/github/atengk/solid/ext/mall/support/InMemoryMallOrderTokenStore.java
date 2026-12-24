package io.github.atengk.solid.ext.mall.support;

import java.time.Duration;
import java.util.Iterator;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * 有界内存下单防重去重键存储（非生产无 Redis 或单元测试兜底）。
 *
 * @author Ateng
 * @since 2026-12-25
 */
public class InMemoryMallOrderTokenStore implements MallOrderTokenStore {

    private static final int MAX_ENTRIES = 10_000;

    private final ConcurrentHashMap<String, Long> tokens = new ConcurrentHashMap<>();

    @Override
    public boolean tryReserve(String key, Duration ttl) {
        long now = System.currentTimeMillis();
        if (tokens.size() >= MAX_ENTRIES) {
            evictExpired(now);
        }
        long expireAt = now + Math.max(1_000L, ttl.toMillis());
        AtomicBoolean reserved = new AtomicBoolean(false);
        tokens.compute(key, (k, existingExpire) -> {
            if (existingExpire == null || existingExpire <= now) {
                reserved.set(true);
                return expireAt;
            }
            return existingExpire;
        });
        return reserved.get();
    }

    @Override
    public void release(String key) {
        tokens.remove(key);
    }

    private void evictExpired(long now) {
        Iterator<Map.Entry<String, Long>> iterator = tokens.entrySet().iterator();
        while (iterator.hasNext()) {
            Map.Entry<String, Long> entry = iterator.next();
            if (entry.getValue() <= now) {
                iterator.remove();
            }
        }
    }
}
