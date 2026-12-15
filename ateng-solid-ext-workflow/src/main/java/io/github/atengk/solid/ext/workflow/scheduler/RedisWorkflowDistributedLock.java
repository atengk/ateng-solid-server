package io.github.atengk.solid.ext.workflow.scheduler;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.script.DefaultRedisScript;

import java.time.Duration;
import java.util.Collections;

/**
 * 基于 {@link StringRedisTemplate} 与 Lua 原子脚本的工作流清理分布式互斥锁实现。
 *
 * @author Ateng
 * @since 2026-12-15
 */
@Slf4j
@RequiredArgsConstructor
public class RedisWorkflowDistributedLock implements WorkflowDistributedLock {

    private static final DefaultRedisScript<Long> RELEASE_SCRIPT = new DefaultRedisScript<>(
            "if redis.call('get', KEYS[1]) == ARGV[1] then return redis.call('del', KEYS[1]) else return 0 end",
            Long.class
    );

    private final StringRedisTemplate redisTemplate;

    @Override
    public boolean tryAcquire(String lockKey, String token, Duration ttl) {
        try {
            Boolean acquired = redisTemplate.opsForValue().setIfAbsent(lockKey, token, ttl);
            return Boolean.TRUE.equals(acquired);
        } catch (Exception ex) {
            log.warn("抢占工作流分布式清理锁失败: lockKey={}, error={}", lockKey, ex.getMessage());
            return false;
        }
    }

    @Override
    public void release(String lockKey, String token) {
        try {
            redisTemplate.execute(RELEASE_SCRIPT, Collections.singletonList(lockKey), token);
        } catch (Exception ex) {
            log.warn("释放工作流分布式清理锁失败: lockKey={}, error={}", lockKey, ex.getMessage());
        }
    }
}
