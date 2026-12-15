package io.github.atengk.solid.ext.sso.server.storage.support;

import io.github.atengk.boot.core.util.JsonUtil;
import io.github.atengk.solid.ext.sso.server.api.event.SsoRuntimeSyncEvent;
import io.github.atengk.solid.ext.sso.server.api.properties.SolidExtSsoServerProperties;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.util.CollectionUtils;

import java.time.Duration;
import java.util.Collection;
import java.util.UUID;

/**
 * 基于 {@link StringRedisTemplate} 的 CORS Set 原子投影与 Pub/Sub 热同步广播实现。
 *
 * @author Ateng
 * @since 2026-12-15
 */
@Slf4j
@RequiredArgsConstructor
public class RedisSsoRuntimeSyncPublisher implements SsoRuntimeSyncPublisher {

    private final StringRedisTemplate redisTemplate;
    private final SolidExtSsoServerProperties properties;

    @Override
    public void replaceCorsOrigins(Collection<String> origins) {
        String targetKey = properties.getCorsOriginsRedisKey();
        try {
            if (CollectionUtils.isEmpty(origins)) {
                redisTemplate.delete(targetKey);
                return;
            }
            String tempKey = targetKey + ":tmp:" + UUID.randomUUID().toString().replace("-", "");
            String[] members = origins.toArray(String[]::new);
            redisTemplate.opsForSet().add(tempKey, members);
            redisTemplate.expire(tempKey, Duration.ofSeconds(60));
            redisTemplate.rename(tempKey, targetKey);
        } catch (RuntimeException ex) {
            log.warn("刷新 SSO 客户端 CORS 来源 Redis Set 投影失败: key={}", targetKey, ex);
        }
    }

    @Override
    public void publish(SsoRuntimeSyncEvent event) {
        if (event == null) {
            return;
        }
        String channel = properties.getRuntimeSyncChannel();
        try {
            String payload = JsonUtil.getObjectMapper().writeValueAsString(event);
            redisTemplate.convertAndSend(channel, payload);
        } catch (Exception ex) {
            log.warn("发送 SSO 运行态热同步 Pub/Sub 事件失败: channel={}, type={}", channel, event.getType(), ex);
        }
    }
}
