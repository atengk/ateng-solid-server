package io.github.atengk.solid.ext.open.platform.support;

import org.springframework.beans.factory.DisposableBean;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.SmartInitializingSingleton;
import org.springframework.data.redis.connection.MessageListener;
import org.springframework.data.redis.listener.ChannelTopic;
import org.springframework.data.redis.listener.RedisMessageListenerContainer;

import java.nio.charset.StandardCharsets;

/**
 * 开放平台 Redis Pub/Sub 缓存热驱逐订阅注册器；当容器中存在 {@link RedisMessageListenerContainer} 时自动挂接监听并在销毁时卸载。
 *
 * @author Ateng
 * @since 2026-12-12
 */
public class OpenPlatformCacheEvictRegistrar implements SmartInitializingSingleton, DisposableBean {

    private final ObjectProvider<RedisMessageListenerContainer> containerProvider;
    private final OpenPlatformCacheService cacheService;
    private MessageListener registeredListener;

    public OpenPlatformCacheEvictRegistrar(
            ObjectProvider<RedisMessageListenerContainer> containerProvider,
            OpenPlatformCacheService cacheService
    ) {
        this.containerProvider = containerProvider;
        this.cacheService = cacheService;
    }

    @Override
    public void afterSingletonsInstantiated() {
        RedisMessageListenerContainer container = containerProvider.getIfAvailable();
        if (container == null) {
            return;
        }
        registeredListener = (message, pattern) -> {
            if (message == null || message.getBody() == null) {
                return;
            }
            cacheService.handleEvictMessage(new String(message.getBody(), StandardCharsets.UTF_8));
        };
        container.addMessageListener(
                registeredListener,
                ChannelTopic.of(OpenPlatformCacheService.CACHE_EVICT_CHANNEL)
        );
    }

    @Override
    public void destroy() {
        if (registeredListener == null) {
            return;
        }
        RedisMessageListenerContainer container = containerProvider.getIfAvailable();
        if (container != null) {
            container.removeMessageListener(
                    registeredListener,
                    ChannelTopic.of(OpenPlatformCacheService.CACHE_EVICT_CHANNEL)
            );
        }
        registeredListener = null;
    }
}
