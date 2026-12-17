package io.github.atengk.solid.ext.document.scheduler;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.dao.DataAccessException;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.script.DefaultRedisScript;

import java.time.Duration;
import java.util.Collections;

/**
 * 基于 Redis {@code SET NX PX} 与原子 Lua 释放脚本的分布式防重入清理锁。
 *
 * @author Ateng
 * @since 2026-12-17
 */
@Slf4j
@RequiredArgsConstructor
public class RedisDocCleanupLock implements DocCleanupLock {

    private static final DefaultRedisScript<Long> RELEASE_SCRIPT = new DefaultRedisScript<>(
            "if redis.call('GET', KEYS[1]) == ARGV[1] then "
                    + "  return redis.call('DEL', KEYS[1]) "
                    + "else "
                    + "  return 0 "
                    + "end",
            Long.class
    );

    private final StringRedisTemplate redisTemplate;

    @Override
    public boolean tryAcquire(String key, String token, Duration ttl) {
        try {
            Boolean acquired = redisTemplate.opsForValue().setIfAbsent(key, token, ttl);
            return Boolean.TRUE.equals(acquired);
        } catch (DataAccessException ex) {
            log.warn("获取文档清理分布式锁失败，跳过本轮任务: key={}, error={}", key, ex.getMessage());
            return false;
        }
    }

    @Override
    public void release(String key, String token) {
        try {
            redisTemplate.execute(RELEASE_SCRIPT, Collections.singletonList(key), token);
        } catch (DataAccessException ex) {
            log.warn("释放文档清理分布式锁失败，等待租约自然过期: key={}, error={}", key, ex.getMessage());
        }
    }
}
