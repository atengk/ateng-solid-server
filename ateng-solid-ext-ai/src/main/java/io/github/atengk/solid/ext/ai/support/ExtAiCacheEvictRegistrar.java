package io.github.atengk.solid.ext.ai.support;

import org.springframework.beans.factory.DisposableBean;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.SmartInitializingSingleton;
import org.springframework.data.redis.connection.MessageListener;
import org.springframework.data.redis.listener.ChannelTopic;
import org.springframework.data.redis.listener.RedisMessageListenerContainer;

import java.nio.charset.StandardCharsets;

/**
 * AI 注册表 Redis Pub/Sub 热驱逐订阅注册器；容器存在 {@link RedisMessageListenerContainer} 时自动挂接并在销毁时卸载。
 *
 * @author Ateng
 * @since 2026-12-17
 */
public class ExtAiCacheEvictRegistrar implements SmartInitializingSingleton, DisposableBean {

    private final ObjectProvider<RedisMessageListenerContainer> containerProvider;
    private final ExtAiCacheCoordinator cacheCoordinator;
    private MessageListener registeredListener;

    public ExtAiCacheEvictRegistrar(
            ObjectProvider<RedisMessageListenerContainer> containerProvider,
            ExtAiCacheCoordinator cacheCoordinator
    ) {
        this.containerProvider = containerProvider;
        this.cacheCoordinator = cacheCoordinator;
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
            cacheCoordinator.handleEvictMessage(new String(message.getBody(), StandardCharsets.UTF_8));
        };
        container.addMessageListener(registeredListener, ChannelTopic.of(ExtAiCacheCoordinator.EVICT_TOPIC));
    }

    @Override
    public void destroy() {
        if (registeredListener == null) {
            return;
        }
        RedisMessageListenerContainer container = containerProvider.getIfAvailable();
        if (container != null) {
            container.removeMessageListener(registeredListener, ChannelTopic.of(ExtAiCacheCoordinator.EVICT_TOPIC));
        }
        registeredListener = null;
    }
}
