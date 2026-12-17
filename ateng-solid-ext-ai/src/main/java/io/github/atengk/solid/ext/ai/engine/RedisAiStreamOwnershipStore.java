package io.github.atengk.solid.ext.ai.engine;

import com.fasterxml.jackson.databind.ObjectMapper;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.util.StringUtils;

import java.time.Duration;

/**
 * 基于 Redis 短周期键 {@code solid:ext:ai:stream:{streamId}} 的分布式流归属权存储，
 * 支撑跨负载均衡节点精确校验与拒绝越权中止请求。
 *
 * @author Ateng
 * @since 2026-12-17
 */
@Slf4j
@RequiredArgsConstructor
public class RedisAiStreamOwnershipStore implements AiStreamOwnershipStore {

    private static final String KEY_PREFIX = "solid:ext:ai:stream:";

    private final StringRedisTemplate redisTemplate;
    private final ObjectMapper objectMapper;

    @Override
    public void register(String streamId, StreamOwner owner, Duration ttl) {
        if (!StringUtils.hasText(streamId) || owner == null) {
            return;
        }
        Duration effectiveTtl = ttl != null && !ttl.isNegative() && !ttl.isZero()
                ? ttl
                : Duration.ofMinutes(6);
        try {
            String json = objectMapper.writeValueAsString(owner);
            redisTemplate.opsForValue().set(buildKey(streamId), json, effectiveTtl);
        } catch (Exception ex) {
            log.warn("写入 Redis 流归属权失败: streamId={}, error={}", streamId, ex.getMessage());
        }
    }

    @Override
    public StreamOwner find(String streamId) {
        if (!StringUtils.hasText(streamId)) {
            return null;
        }
        try {
            String json = redisTemplate.opsForValue().get(buildKey(streamId));
            if (!StringUtils.hasText(json)) {
                return null;
            }
            return objectMapper.readValue(json, StreamOwner.class);
        } catch (Exception ex) {
            log.warn("读取 Redis 流归属权失败: streamId={}, error={}", streamId, ex.getMessage());
            return null;
        }
    }

    @Override
    public void remove(String streamId) {
        if (!StringUtils.hasText(streamId)) {
            return;
        }
        try {
            redisTemplate.delete(buildKey(streamId));
        } catch (Exception ex) {
            log.debug("删除 Redis 流归属权失败: streamId={}, error={}", streamId, ex.getMessage());
        }
    }

    private static String buildKey(String streamId) {
        return KEY_PREFIX + streamId.trim();
    }
}
