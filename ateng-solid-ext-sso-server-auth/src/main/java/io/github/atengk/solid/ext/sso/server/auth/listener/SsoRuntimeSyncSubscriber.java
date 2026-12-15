package io.github.atengk.solid.ext.sso.server.auth.listener;

import io.github.atengk.boot.core.util.JsonUtil;
import io.github.atengk.boot.oauth2.server.spi.OAuth2TokenStore;
import io.github.atengk.solid.ext.sso.server.api.event.SsoRuntimeSyncEvent;
import io.github.atengk.solid.ext.sso.server.api.properties.SolidExtSsoServerProperties;
import io.github.atengk.solid.ext.sso.server.auth.cache.SsoAuthRuntimeCache;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.DisposableBean;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.SmartInitializingSingleton;
import org.springframework.data.redis.connection.Message;
import org.springframework.data.redis.connection.MessageListener;
import org.springframework.data.redis.listener.ChannelTopic;
import org.springframework.data.redis.listener.RedisMessageListenerContainer;
import org.springframework.util.StringUtils;

import java.nio.charset.StandardCharsets;
import java.time.Clock;

/**
 * 复用容器级 {@link RedisMessageListenerContainer} 的 SSO 运行态热同步订阅器，
 * 处理 {@code CLIENT_EVICT} / {@code CLIENT_REVOKE} / {@code JWK_EVICT} / {@code CORS_REFRESH}
 * / {@code SUBJECT_REVOKE} / {@code CONSENT_REVOKE} 全部 6 类事件。
 *
 * @author Ateng
 * @since 2026-12-15
 */
@Slf4j
@RequiredArgsConstructor
public class SsoRuntimeSyncSubscriber implements MessageListener, SmartInitializingSingleton, DisposableBean {

    private final ObjectProvider<RedisMessageListenerContainer> containerProvider;
    private final SsoAuthRuntimeCache runtimeCache;
    private final ObjectProvider<OAuth2TokenStore> tokenStoreProvider;
    private final ObjectProvider<Clock> clockProvider;
    private final SolidExtSsoServerProperties properties;

    @Override
    public void afterSingletonsInstantiated() {
        RedisMessageListenerContainer container = containerProvider.getIfAvailable();
        if (container == null || !StringUtils.hasText(properties.getRuntimeSyncChannel())) {
            return;
        }
        container.addMessageListener(this, new ChannelTopic(properties.getRuntimeSyncChannel()));
    }

    @Override
    public void destroy() {
        RedisMessageListenerContainer container = containerProvider.getIfAvailable();
        if (container == null) {
            return;
        }
        container.removeMessageListener(this);
    }

    @Override
    public void onMessage(Message message, byte[] pattern) {
        if (message == null || message.getBody() == null || message.getBody().length == 0) {
            return;
        }
        String payload = new String(message.getBody(), StandardCharsets.UTF_8);
        try {
            SsoRuntimeSyncEvent event = JsonUtil.getObjectMapper().readValue(payload, SsoRuntimeSyncEvent.class);
            handleEvent(event);
        } catch (Exception ex) {
            log.warn("解析 SSO 运行态热同步 Pub/Sub 消息失败: payload={}", payload, ex);
        }
    }

    /**
     * 执行单个同步事件的本地缓存驱逐或令牌家族级联吊销（亦供单元测试直调）。
     *
     * @param event 同步事件
     */
    public void handleEvent(SsoRuntimeSyncEvent event) {
        if (event == null || !StringUtils.hasText(event.getType())) {
            return;
        }
        switch (event.getType()) {
            case SsoRuntimeSyncEvent.CLIENT_EVICT, SsoRuntimeSyncEvent.CLIENT_REVOKE -> {
                runtimeCache.evictClient(event.getClientId());
                runtimeCache.evictAllowedOrigins();
            }
            case SsoRuntimeSyncEvent.JWK_EVICT -> runtimeCache.evictPublicJwks();
            case SsoRuntimeSyncEvent.CORS_REFRESH -> runtimeCache.evictAllowedOrigins();
            case SsoRuntimeSyncEvent.SUBJECT_REVOKE -> revokeSubjectFamilies(event.getTenantId(), event.getUserId(), null);
            case SsoRuntimeSyncEvent.CONSENT_REVOKE -> {
                if (StringUtils.hasText(event.getClientId())) {
                    revokeSubjectFamilies(event.getTenantId(), event.getUserId(), event.getClientId().trim());
                }
            }
            default -> log.warn("忽略未知 SSO 运行态同步事件类型: type={}", event.getType());
        }
    }

    private void revokeSubjectFamilies(Long tenantId, Long userId, String clientId) {
        if (tenantId == null || userId == null) {
            return;
        }
        OAuth2TokenStore tokenStore = tokenStoreProvider.getIfAvailable();
        if (tokenStore == null) {
            return;
        }
        Clock clock = clockProvider.getIfAvailable(Clock::systemUTC);
        tokenStore.revokeTokenFamiliesBySubject(
                String.valueOf(userId),
                String.valueOf(tenantId),
                clientId,
                clock.instant()
        );
    }
}
