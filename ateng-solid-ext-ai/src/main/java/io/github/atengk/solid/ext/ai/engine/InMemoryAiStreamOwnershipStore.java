package io.github.atengk.solid.ext.ai.engine;

import org.springframework.util.StringUtils;

import java.time.Duration;
import java.time.Instant;
import java.util.concurrent.ConcurrentHashMap;

/**
 * 单机内存版 SSE 流式会话归属权存储（无 Redis 环境回退兜底）。
 *
 * @author Ateng
 * @since 2026-12-17
 */
public class InMemoryAiStreamOwnershipStore implements AiStreamOwnershipStore {

    private final ConcurrentHashMap<String, Entry> store = new ConcurrentHashMap<>();

    @Override
    public void register(String streamId, StreamOwner owner, Duration ttl) {
        if (!StringUtils.hasText(streamId) || owner == null) {
            return;
        }
        long ttlMs = ttl != null && !ttl.isNegative() && !ttl.isZero() ? ttl.toMillis() : 360_000L;
        store.put(streamId, new Entry(owner, Instant.now().toEpochMilli() + ttlMs));
        if (store.size() > 2000) {
            long now = Instant.now().toEpochMilli();
            store.entrySet().removeIf(e -> e.getValue().expireAtMs() <= now);
        }
    }

    @Override
    public StreamOwner find(String streamId) {
        if (!StringUtils.hasText(streamId)) {
            return null;
        }
        Entry entry = store.get(streamId);
        if (entry == null) {
            return null;
        }
        if (Instant.now().toEpochMilli() > entry.expireAtMs()) {
            store.remove(streamId, entry);
            return null;
        }
        return entry.owner();
    }

    @Override
    public void remove(String streamId) {
        if (!StringUtils.hasText(streamId)) {
            return;
        }
        store.remove(streamId);
    }

    private record Entry(StreamOwner owner, long expireAtMs) {
    }
}
