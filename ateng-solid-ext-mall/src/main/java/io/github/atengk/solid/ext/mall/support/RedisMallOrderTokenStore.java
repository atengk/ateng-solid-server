package io.github.atengk.solid.ext.mall.support;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.data.redis.core.StringRedisTemplate;

import java.time.Duration;

/**
 * 基于 {@link StringRedisTemplate} 的下单 {@code clientOrderToken} 分布式防重存储。
 *
 * @author Ateng
 * @since 2026-12-25
 */
@Slf4j
@RequiredArgsConstructor
public class RedisMallOrderTokenStore implements MallOrderTokenStore {

    private final StringRedisTemplate redisTemplate;

    @Override
    public boolean tryReserve(String key, Duration ttl) {
        Boolean ok = redisTemplate.opsForValue().setIfAbsent(key, "1", ttl);
        return Boolean.TRUE.equals(ok);
    }

    @Override
    public void release(String key) {
        try {
            redisTemplate.delete(key);
        } catch (RuntimeException ex) {
            log.warn("释放下单防重键失败: key={}, error={}", key, ex.getMessage());
        }
    }
}
