package io.github.atengk.solid.ext.taskcenter.engine;

import java.time.Duration;
import java.util.Collection;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * 异步任务热进度本地内存缓存实现（未装配 Redis 时的有界 TTL 兜底）。
 *
 * @author Ateng
 * @since 2026-12-15
 */
public class LocalTaskProgressStore implements TaskProgressStore {

    private static final long PROGRESS_TTL_MS = Duration.ofMinutes(15).toMillis();

    private final ConcurrentHashMap<Long, CachedSnapshot> cache = new ConcurrentHashMap<>();

    @Override
    public void save(Long taskId, TaskProgressSnapshot snapshot) {
        if (taskId == null || snapshot == null) {
            return;
        }
        cache.put(taskId, new CachedSnapshot(snapshot, System.currentTimeMillis() + PROGRESS_TTL_MS));
    }

    @Override
    public TaskProgressSnapshot get(Long taskId) {
        if (taskId == null) {
            return null;
        }
        CachedSnapshot entry = cache.get(taskId);
        if (entry == null) {
            return null;
        }
        if (entry.expireAtMs() < System.currentTimeMillis()) {
            cache.remove(taskId, entry);
            return null;
        }
        return entry.snapshot();
    }

    @Override
    public Map<Long, TaskProgressSnapshot> getBatch(Collection<Long> taskIds) {
        if (taskIds == null || taskIds.isEmpty()) {
            return Collections.emptyMap();
        }
        Map<Long, TaskProgressSnapshot> result = new LinkedHashMap<>(taskIds.size());
        for (Long taskId : taskIds) {
            TaskProgressSnapshot snapshot = get(taskId);
            if (snapshot != null) {
                result.put(taskId, snapshot);
            }
        }
        return result.isEmpty() ? Collections.emptyMap() : Collections.unmodifiableMap(result);
    }

    @Override
    public void evict(Long taskId) {
        if (taskId != null) {
            cache.remove(taskId);
        }
    }

    private record CachedSnapshot(TaskProgressSnapshot snapshot, long expireAtMs) {
    }
}
