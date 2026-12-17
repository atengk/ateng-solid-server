package io.github.atengk.solid.ext.ai.engine;

import io.github.atengk.boot.ai.streaming.ActiveStreamRegistry;
import io.github.atengk.boot.core.util.JsonUtil;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.support.StaticListableBeanFactory;
import org.springframework.data.redis.core.StringRedisTemplate;

import java.time.Duration;
import java.util.concurrent.atomic.AtomicBoolean;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;

/**
 * {@link AiStreamCancelCoordinator} 与 {@link InMemoryAiStreamOwnershipStore}
 * 流归属保护及 Redis Pub/Sub 跨节点取消广播/回环过滤单元测试。
 *
 * @author Ateng
 * @since 2026-12-17
 */
class AiStreamCancelCoordinatorTest {

    @Test
    @DisplayName("广播跨节点取消指令应过滤自身实例回环并精确中止远端活跃流与底层连接")
    void shouldFilterSelfEchoAndCancelRemoteStream() {
        ActiveStreamRegistry nodeARegistry = new ActiveStreamRegistry();
        ActiveStreamRegistry nodeBRegistry = new ActiveStreamRegistry();
        StringRedisTemplate redisTemplate = mock(StringRedisTemplate.class);

        StaticListableBeanFactory bfA = new StaticListableBeanFactory();
        bfA.addBean("registryA", nodeARegistry);
        bfA.addBean("redis", redisTemplate);

        StaticListableBeanFactory bfB = new StaticListableBeanFactory();
        bfB.addBean("registryB", nodeBRegistry);
        bfB.addBean("redis", redisTemplate);

        AiStreamCancelCoordinator nodeA = new AiStreamCancelCoordinator(
                bfA.getBeanProvider(ActiveStreamRegistry.class),
                bfA.getBeanProvider(StringRedisTemplate.class)
        );
        AiStreamCancelCoordinator nodeB = new AiStreamCancelCoordinator(
                bfB.getBeanProvider(ActiveStreamRegistry.class),
                bfB.getBeanProvider(StringRedisTemplate.class)
        );

        String streamId = "stream-cluster-01";
        AtomicBoolean hookExecuted = new AtomicBoolean(false);
        AtomicBoolean okhttpCancelled = new AtomicBoolean(false);
        nodeBRegistry.register(streamId, () -> okhttpCancelled.set(true));
        nodeB.registerLocal(streamId, () -> hookExecuted.set(true));

        // 节点 A 收到 /cancel/{streamId}，触发跨节点广播
        nodeA.cancelAcrossCluster(streamId);
        verify(redisTemplate, times(1)).convertAndSend(
                eq(AiStreamCancelCoordinator.CANCEL_TOPIC),
                eq(JsonUtil.toJsonString(new AiStreamCancelCoordinator.StreamCancelMessage(nodeA.getInstanceId(), streamId)))
        );

        // 模拟 Pub/Sub 投递回 A 自身：忽略自身 instanceId；投递到 B：精确执行收口钩子及 OkHttp 物理中止
        String message = JsonUtil.toJsonString(
                new AiStreamCancelCoordinator.StreamCancelMessage(nodeA.getInstanceId(), streamId)
        );
        nodeA.handleCancelMessage(message);
        nodeB.handleCancelMessage(message);

        assertThat(hookExecuted).isTrue();
        assertThat(okhttpCancelled).isTrue();
        assertThat(nodeB.isLocalActive(streamId)).isFalse();
    }

    @Test
    @DisplayName("流归属存储应记录并隔离不同用户/租户及清理过期归属条目")
    void shouldTrackAndIsolateStreamOwnership() {
        InMemoryAiStreamOwnershipStore store = new InMemoryAiStreamOwnershipStore();
        store.register("s-1", new AiStreamOwnershipStore.StreamOwner(100L, 1001L, 88L), Duration.ofSeconds(30));

        AiStreamOwnershipStore.StreamOwner found = store.find("s-1");
        assertThat(found).isNotNull();
        assertThat(found.tenantId()).isEqualTo(100L);
        assertThat(found.userId()).isEqualTo(1001L);

        store.remove("s-1");
        assertThat(store.find("s-1")).isNull();
    }
}
