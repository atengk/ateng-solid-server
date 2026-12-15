package io.github.atengk.solid.ext.taskcenter.engine;

import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.DisposableBean;
import org.springframework.beans.factory.InitializingBean;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.data.redis.connection.Message;
import org.springframework.data.redis.connection.MessageListener;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.listener.ChannelTopic;
import org.springframework.data.redis.listener.RedisMessageListenerContainer;
import org.springframework.util.StringUtils;

import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.function.LongConsumer;

/**
 * 基于 Redis 短标记键（TTL 30 分钟）与 {@code Pub/Sub} 频道的跨实例取消广播总线。
 * <p>
 * 复用底座容器既有 {@link RedisMessageListenerContainer} 挂载与卸载频道监听器，严禁重复声明容器 Bean。
 * </p>
 *
 * @author Ateng
 * @since 2026-12-15
 */
@Slf4j
public class RedisTaskCancelBus implements TaskCancelBus, InitializingBean, DisposableBean {

    /**
     * Redis 取消短标记键前缀
     */
    public static final String CANCEL_KEY_PREFIX = "solid:ext:task-center:cancel:";

    /**
     * Redis 跨实例取消唤醒 Pub/Sub 频道名称
     */
    public static final String CANCEL_CHANNEL = "solid:ext:task-center:cancel";

    private static final Duration CANCEL_MARKER_TTL = Duration.ofMinutes(30);

    private final StringRedisTemplate redisTemplate;
    private final ObjectProvider<RedisMessageListenerContainer> listenerContainerProvider;
    private final MessageListener messageListener;
    private volatile LongConsumer localListener;
    private volatile RedisMessageListenerContainer attachedContainer;

    /**
     * 构造 Redis 跨实例取消信号总线。
     *
     * @param redisTemplate             StringRedisTemplate
     * @param listenerContainerProvider Redis Pub/Sub 监听容器提供器
     */
    public RedisTaskCancelBus(
            StringRedisTemplate redisTemplate,
            ObjectProvider<RedisMessageListenerContainer> listenerContainerProvider
    ) {
        this.redisTemplate = redisTemplate;
        this.listenerContainerProvider = listenerContainerProvider;
        this.messageListener = this::onPubSubMessage;
    }

    @Override
    public void afterPropertiesSet() {
        RedisMessageListenerContainer container = listenerContainerProvider != null
                ? listenerContainerProvider.getIfAvailable()
                : null;
        if (container != null) {
            container.addMessageListener(messageListener, ChannelTopic.of(CANCEL_CHANNEL));
            this.attachedContainer = container;
        }
    }

    @Override
    public void destroy() {
        RedisMessageListenerContainer container = this.attachedContainer;
        if (container != null) {
            container.removeMessageListener(messageListener, ChannelTopic.of(CANCEL_CHANNEL));
            this.attachedContainer = null;
        }
    }

    @Override
    public void markAndBroadcastCancel(Long taskId) {
        if (taskId == null) {
            return;
        }
        try {
            redisTemplate.opsForValue().set(CANCEL_KEY_PREFIX + taskId, "1", CANCEL_MARKER_TTL);
            redisTemplate.convertAndSend(CANCEL_CHANNEL, String.valueOf(taskId));
        } catch (Exception ex) {
            log.warn("写入或广播任务取消信号失败（DB CAS 仍已生效）: taskId={}, error={}", taskId, ex.getMessage());
        }
    }

    @Override
    public boolean isCancelledMarked(Long taskId) {
        if (taskId == null) {
            return false;
        }
        try {
            return Boolean.TRUE.equals(redisTemplate.hasKey(CANCEL_KEY_PREFIX + taskId));
        } catch (Exception ex) {
            log.debug("读取 Redis 任务取消标记异常（回退本地取消位）: taskId={}, error={}", taskId, ex.getMessage());
            return false;
        }
    }

    @Override
    public void registerListener(LongConsumer listener) {
        this.localListener = listener;
    }

    private void onPubSubMessage(Message message, byte[] pattern) {
        if (message == null || message.getBody() == null) {
            return;
        }
        String raw = new String(message.getBody(), StandardCharsets.UTF_8).trim();
        if (!StringUtils.hasText(raw)) {
            return;
        }
        String normalized = raw.replace("\"", "").trim();
        try {
            long taskId = Long.parseLong(normalized);
            LongConsumer consumer = this.localListener;
            if (consumer != null) {
                consumer.accept(taskId);
            }
        } catch (NumberFormatException ignored) {
            log.debug("忽略非任务 ID 格式的取消广播消息: payload={}", raw);
        }
    }
}
