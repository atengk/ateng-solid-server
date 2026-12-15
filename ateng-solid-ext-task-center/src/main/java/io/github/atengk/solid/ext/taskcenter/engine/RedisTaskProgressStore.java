package io.github.atengk.solid.ext.taskcenter.engine;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.util.StringUtils;

import java.time.Duration;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 基于 Redis 热键（TTL 15 分钟）与 {@code multiGet} 批量读取的分布式进度缓存实现。
 *
 * @author Ateng
 * @since 2026-12-15
 */
@Slf4j
@RequiredArgsConstructor
public class RedisTaskProgressStore implements TaskProgressStore {

    private static final String KEY_PREFIX = "solid:ext:task-center:progress:";
    private static final Duration PROGRESS_TTL = Duration.ofMinutes(15);

    private final StringRedisTemplate redisTemplate;
    private final ObjectMapper objectMapper;

    @Override
    public void save(Long taskId, TaskProgressSnapshot snapshot) {
        if (taskId == null || snapshot == null) {
            return;
        }
        try {
            String json = objectMapper.writeValueAsString(snapshot);
            redisTemplate.opsForValue().set(key(taskId), json, PROGRESS_TTL);
        } catch (Exception ex) {
            log.debug("写入任务热进度缓存失败（已降级忽略）: taskId={}, error={}", taskId, ex.getMessage());
        }
    }

    @Override
    public TaskProgressSnapshot get(Long taskId) {
        if (taskId == null) {
            return null;
        }
        try {
            String json = redisTemplate.opsForValue().get(key(taskId));
            return deserialize(json);
        } catch (Exception ex) {
            log.debug("读取任务热进度缓存失败（回落数据库列）: taskId={}, error={}", taskId, ex.getMessage());
            return null;
        }
    }

    @Override
    public Map<Long, TaskProgressSnapshot> getBatch(Collection<Long> taskIds) {
        if (taskIds == null || taskIds.isEmpty()) {
            return Collections.emptyMap();
        }
        List<Long> idList = new ArrayList<>(taskIds.size());
        List<String> keys = new ArrayList<>(taskIds.size());
        for (Long id : taskIds) {
            if (id != null) {
                idList.add(id);
                keys.add(key(id));
            }
        }
        if (keys.isEmpty()) {
            return Collections.emptyMap();
        }
        try {
            List<String> values = redisTemplate.opsForValue().multiGet(keys);
            if (values == null || values.isEmpty()) {
                return Collections.emptyMap();
            }
            Map<Long, TaskProgressSnapshot> result = new LinkedHashMap<>(idList.size());
            int count = Math.min(idList.size(), values.size());
            for (int i = 0; i < count; i++) {
                TaskProgressSnapshot snapshot = deserialize(values.get(i));
                if (snapshot != null) {
                    result.put(idList.get(i), snapshot);
                }
            }
            return result.isEmpty() ? Collections.emptyMap() : Collections.unmodifiableMap(result);
        } catch (Exception ex) {
            log.debug("批量读取任务热进度缓存失败（回落数据库列）: error={}", ex.getMessage());
            return Collections.emptyMap();
        }
    }

    @Override
    public void evict(Long taskId) {
        if (taskId == null) {
            return;
        }
        try {
            redisTemplate.delete(key(taskId));
        } catch (Exception ex) {
            log.debug("清理任务热进度缓存失败（已忽略）: taskId={}, error={}", taskId, ex.getMessage());
        }
    }

    private TaskProgressSnapshot deserialize(String json) {
        if (!StringUtils.hasText(json)) {
            return null;
        }
        try {
            return objectMapper.readValue(json, TaskProgressSnapshot.class);
        } catch (JsonProcessingException ex) {
            log.debug("反序列化任务热进度失败: error={}", ex.getMessage());
            return null;
        }
    }

    private static String key(Long taskId) {
        return KEY_PREFIX + taskId;
    }
}
