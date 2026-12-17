package io.github.atengk.solid.ext.ai.engine;

import org.springframework.beans.factory.DisposableBean;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.SmartInitializingSingleton;
import org.springframework.data.redis.connection.MessageListener;
import org.springframework.data.redis.listener.ChannelTopic;
import org.springframework.data.redis.listener.RedisMessageListenerContainer;

import java.nio.charset.StandardCharsets;

/**
 * 命名 SSE 流式生成跨节点取消 Redis Pub/Sub 订阅注册器。
 *
 * @author Ateng
 * @since 2026-12-17
 */
public class ExtAiStreamCancelRegistrar implements SmartInitializingSingleton, DisposableBean {

    private final ObjectProvider<RedisMessageListenerContainer> containerProvider;
    private final AiStreamCancelCoordinator cancelCoordinator;
    private MessageListener registeredListener;

    public ExtAiStreamCancelRegistrar(
            ObjectProvider<RedisMessageListenerContainer> containerProvider,
            AiStreamCancelCoordinator cancelCoordinator
    ) {
        this.containerProvider = containerProvider;
        this.cancelCoordinator = cancelCoordinator;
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
            cancelCoordinator.handleCancelMessage(new String(message.getBody(), StandardCharsets.UTF_8));
        };
        container.addMessageListener(registeredListener, ChannelTopic.of(AiStreamCancelCoordinator.CANCEL_TOPIC));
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
                    ChannelTopic.of(AiStreamCancelCoordinator.CANCEL_TOPIC)
            );
        }
        registeredListener = null;
    }
}
