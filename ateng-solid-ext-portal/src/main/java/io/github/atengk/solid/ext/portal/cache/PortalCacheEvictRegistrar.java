package io.github.atengk.solid.ext.portal.cache;

import org.springframework.beans.factory.DisposableBean;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.SmartInitializingSingleton;
import org.springframework.data.redis.connection.MessageListener;
import org.springframework.data.redis.listener.ChannelTopic;
import org.springframework.data.redis.listener.RedisMessageListenerContainer;

import java.nio.charset.StandardCharsets;

/**
 * 门户域名缓存 Redis Pub/Sub 集群热驱逐订阅注册器；存在 {@link RedisMessageListenerContainer} 时自动挂接并在销毁时卸载。
 *
 * @author Ateng
 * @since 2026-12-31
 */
public class PortalCacheEvictRegistrar implements SmartInitializingSingleton, DisposableBean {

    private final ObjectProvider<RedisMessageListenerContainer> containerProvider;
    private final PortalSiteCacheService cacheService;
    private MessageListener registeredListener;

    public PortalCacheEvictRegistrar(
            ObjectProvider<RedisMessageListenerContainer> containerProvider,
            PortalSiteCacheService cacheService
    ) {
        this.containerProvider = containerProvider;
        this.cacheService = cacheService;
    }

    @Override
    public void afterSingletonsInstantiated() {
        RedisMessageListenerContainer container = containerProvider != null ? containerProvider.getIfAvailable() : null;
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
                ChannelTopic.of(PortalSiteCacheService.CACHE_EVICT_CHANNEL)
        );
    }

    @Override
    public void destroy() {
        if (registeredListener == null) {
            return;
        }
        RedisMessageListenerContainer container = containerProvider != null ? containerProvider.getIfAvailable() : null;
        if (container != null) {
            container.removeMessageListener(
                    registeredListener,
                    ChannelTopic.of(PortalSiteCacheService.CACHE_EVICT_CHANNEL)
            );
        }
        registeredListener = null;
    }
}
