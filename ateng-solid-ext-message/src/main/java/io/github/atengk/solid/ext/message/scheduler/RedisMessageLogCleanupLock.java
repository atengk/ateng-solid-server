package io.github.atengk.solid.ext.message.scheduler;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.script.DefaultRedisScript;

import java.time.Duration;
import java.util.Collections;

/**
 * 基于 {@link StringRedisTemplate} 与原子 Lua 脚本的消息台账低峰清理分布式互斥锁实现。
 *
 * @author Ateng
 * @since 2026-12-13
 */
@Slf4j
@RequiredArgsConstructor
public class RedisMessageLogCleanupLock implements MessageLogCleanupLock {

    private static final DefaultRedisScript<Long> RELEASE_LOCK_SCRIPT = new DefaultRedisScript<>(
            "if redis.call('get', KEYS[1]) == ARGV[1] then return redis.call('del', KEYS[1]) else return 0 end",
            Long.class
    );

    private final StringRedisTemplate redisTemplate;

    /**
     * 执行 {@code SET NX PX} 尝试抢占分布式锁。
     *
     * @param lockKey 锁键名
     * @param token   节点锁持有令牌
     * @param ttl     锁最大占用租约
     * @return 抢占成功返回 {@code true}；锁已被占用或 Redis 异常返回 {@code false}
     */
    @Override
    public boolean tryAcquire(String lockKey, String token, Duration ttl) {
        try {
            Boolean acquired = redisTemplate.opsForValue().setIfAbsent(lockKey, token, ttl);
            return Boolean.TRUE.equals(acquired);
        } catch (Exception ex) {
            log.warn("抢占消息台账清理分布式锁失败，取消本节点本轮清理: error={}", ex.getMessage());
            return false;
        }
    }

    /**
     * 执行 Lua 原子脚本校对令牌并释放锁。
     *
     * @param lockKey 锁键名
     * @param token   节点锁持有令牌
     */
    @Override
    public void release(String lockKey, String token) {
        try {
            redisTemplate.execute(RELEASE_LOCK_SCRIPT, Collections.singletonList(lockKey), token);
        } catch (Exception ex) {
            log.warn("释放消息台账清理分布式锁失败: error={}", ex.getMessage());
        }
    }
}
