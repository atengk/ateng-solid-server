package io.github.atengk.solid.ext.ai.engine;

import io.github.atengk.boot.ai.streaming.ActiveStreamRegistry;
import io.github.atengk.boot.core.util.JsonUtil;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.util.StringUtils;

import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

/**
 * 命名 SSE 流式生成跨节点取消协调器：
 * 本节点维护取消钩子并协同 {@link ActiveStreamRegistry} 物理切断在途模型连接，
 * 跨节点通过 Redis Pub/Sub {@code solid:ext:ai:stream-cancel} 精准投递取消指令（过滤自身回环）。
 *
 * @author Ateng
 * @since 2026-12-17
 */
@Slf4j
@RequiredArgsConstructor
public class AiStreamCancelCoordinator {

    /**
     * Redis Pub/Sub 跨节点取消广播频道名
     */
    public static final String CANCEL_TOPIC = "solid:ext:ai:stream-cancel";

    private final ObjectProvider<ActiveStreamRegistry> activeStreamRegistryProvider;
    private final ObjectProvider<StringRedisTemplate> redisTemplateProvider;
    private final ConcurrentHashMap<String, Runnable> localCancelHooks = new ConcurrentHashMap<>();
    private final String instanceId = UUID.randomUUID().toString();

    /**
     * 注册本节点在途流式任务的优雅收口回调（负责将消息落为 CANCELLED 并回写估算用量与审计流水）。
     *
     * @param streamId   流式会话标识
     * @param cancelHook 取消收口钩子
     */
    public void registerLocal(String streamId, Runnable cancelHook) {
        if (!StringUtils.hasText(streamId) || cancelHook == null) {
            return;
        }
        localCancelHooks.put(streamId, cancelHook);
    }

    /**
     * 注销已完结或已清理的本节点取消回调。
     *
     * @param streamId 流式会话标识
     */
    public void unregisterLocal(String streamId) {
        if (!StringUtils.hasText(streamId)) {
            return;
        }
        localCancelHooks.remove(streamId);
    }

    /**
     * 查询本节点是否仍持有目标流钩子或底层连接。
     *
     * @param streamId 流式会话标识
     * @return 是否在本节点活跃
     */
    public boolean isLocalActive(String streamId) {
        if (!StringUtils.hasText(streamId)) {
            return false;
        }
        if (localCancelHooks.containsKey(streamId)) {
            return true;
        }
        ActiveStreamRegistry registry = activeStreamRegistryProvider != null
                ? activeStreamRegistryProvider.getIfAvailable()
                : null;
        return registry != null && registry.isActive(streamId);
    }

    /**
     * 触发集群范围中止指定流式任务：先尝试在本节点执行，再通过 Redis Pub/Sub 广播给其他节点执行。
     *
     * @param streamId 目标流式会话标识
     */
    public void cancelAcrossCluster(String streamId) {
        if (!StringUtils.hasText(streamId)) {
            return;
        }
        cancelLocal(streamId);
        StringRedisTemplate redisTemplate = redisTemplateProvider != null
                ? redisTemplateProvider.getIfAvailable()
                : null;
        if (redisTemplate == null) {
            return;
        }
        try {
            String payload = JsonUtil.toJsonString(new StreamCancelMessage(instanceId, streamId));
            redisTemplate.convertAndSend(CANCEL_TOPIC, payload);
        } catch (Exception ex) {
            log.warn("广播 SSE 流跨节点取消指令失败: streamId={}, error={}", streamId, ex.getMessage());
        }
    }

    /**
     * 消费来自 Redis Pub/Sub 的跨节点取消消息（跳过自身节点实例发出的回环消息）。
     *
     * @param rawJson Pub/Sub JSON 消息体
     */
    public void handleCancelMessage(String rawJson) {
        if (!StringUtils.hasText(rawJson)) {
            return;
        }
        try {
            StreamCancelMessage msg = JsonUtil.parseObject(rawJson, StreamCancelMessage.class);
            if (msg == null || instanceId.equals(msg.instanceId()) || !StringUtils.hasText(msg.streamId())) {
                return;
            }
            cancelLocal(msg.streamId());
        } catch (Exception ex) {
            log.warn("解析 SSE 流跨节点取消消息失败: payload={}, error={}", rawJson, ex.getMessage());
        }
    }

    /**
     * 仅在本节点触发流中止钩子与底层 OkHttp 物理连接切断。
     *
     * @param streamId 目标流式会话标识
     */
    public void cancelLocal(String streamId) {
        if (!StringUtils.hasText(streamId)) {
            return;
        }
        Runnable hook = localCancelHooks.remove(streamId);
        if (hook != null) {
            try {
                hook.run();
            } catch (Exception ex) {
                log.debug("执行本地 SSE 取消收口钩子异常: streamId={}, error={}", streamId, ex.getMessage());
            }
        }
        ActiveStreamRegistry registry = activeStreamRegistryProvider != null
                ? activeStreamRegistryProvider.getIfAvailable()
                : null;
        if (registry != null) {
            registry.cancel(streamId);
        }
    }

    String getInstanceId() {
        return instanceId;
    }

    /**
     * Redis Pub/Sub 跨节点取消指令载荷。
     *
     * @param instanceId 发送实例标识
     * @param streamId   目标流式会话标识
     */
    public record StreamCancelMessage(String instanceId, String streamId) {
    }
}
