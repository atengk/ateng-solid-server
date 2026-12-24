package io.github.atengk.solid.ext.mall.support;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.script.DefaultRedisScript;

import java.time.Duration;
import java.util.Collections;

/**
 * 基于 {@link StringRedisTemplate} 与原子 Lua 脚本的商城分布式互斥锁实现。
 *
 * @author Ateng
 * @since 2026-12-25
 */
@Slf4j
@RequiredArgsConstructor
public class RedisMallDistributedLock implements MallDistributedLock {

    private static final DefaultRedisScript<Long> RELEASE_LOCK_SCRIPT = new DefaultRedisScript<>(
            "if redis.call('get', KEYS[1]) == ARGV[1] then return redis.call('del', KEYS[1]) else return 0 end",
            Long.class
    );

    private final StringRedisTemplate redisTemplate;

    @Override
    public boolean tryAcquire(String lockKey, String token, Duration ttl) {
        try {
            Boolean acquired = redisTemplate.opsForValue().setIfAbsent(lockKey, token, ttl);
            return Boolean.TRUE.equals(acquired);
        } catch (RuntimeException ex) {
            log.warn("抢占商城分布式锁失败: key={}, error={}", lockKey, ex.getMessage());
            return false;
        }
    }

    @Override
    public void release(String lockKey, String token) {
        try {
            redisTemplate.execute(RELEASE_LOCK_SCRIPT, Collections.singletonList(lockKey), token);
        } catch (RuntimeException ex) {
            log.warn("释放商城分布式锁失败: key={}, error={}", lockKey, ex.getMessage());
        }
    }
}
