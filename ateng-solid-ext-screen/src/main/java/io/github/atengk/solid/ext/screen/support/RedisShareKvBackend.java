package io.github.atengk.solid.ext.screen.support;

import org.springframework.data.redis.core.StringRedisTemplate;

import java.time.Duration;
import java.util.Collections;
import java.util.Set;
import java.util.concurrent.TimeUnit;

/**
 * 基于 {@link StringRedisTemplate} 的大屏状态键值与集合后端实现（仅在引入 Redis 依赖时加载）。
 *
 * @author Ateng
 * @since 2026-12-12
 */
public class RedisShareKvBackend implements ScreenShareStateStore.KvBackend {

    private final StringRedisTemplate redisTemplate;

    /**
     * 构造 Redis 状态存储后端。
     *
     * @param redisTemplate Redis 字符串操作模板
     */
    public RedisShareKvBackend(StringRedisTemplate redisTemplate) {
        this.redisTemplate = redisTemplate;
    }

    @Override
    public String getValue(String key) {
        return redisTemplate.opsForValue().get(key);
    }

    @Override
    public void setValue(String key, String value, Duration ttl) {
        redisTemplate.opsForValue().set(key, value, ttl);
    }

    @Override
    public void deleteKey(String key) {
        redisTemplate.delete(key);
    }

    @Override
    public void addSetMember(String setKey, String member, Duration ttl) {
        redisTemplate.opsForSet().add(setKey, member);
        Long existingTtl = redisTemplate.getExpire(setKey, TimeUnit.SECONDS);
        if (existingTtl == null || existingTtl < ttl.getSeconds()) {
            redisTemplate.expire(setKey, ttl);
        }
    }

    @Override
    public void removeSetMember(String setKey, String member) {
        redisTemplate.opsForSet().remove(setKey, member);
    }

    @Override
    public Set<String> getSetMembers(String setKey) {
        Set<String> members = redisTemplate.opsForSet().members(setKey);
        return members != null ? members : Collections.emptySet();
    }

    @Override
    public long incrementWithTtl(String key, Duration ttl) {
        Long value = redisTemplate.opsForValue().increment(key);
        if (value != null && value == 1L) {
            redisTemplate.expire(key, ttl);
        }
        return value != null ? value : 1L;
    }
}
