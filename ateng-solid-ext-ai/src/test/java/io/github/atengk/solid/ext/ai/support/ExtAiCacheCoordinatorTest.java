package io.github.atengk.solid.ext.ai.support;

import io.github.atengk.boot.ai.prompt.PromptRegistry;
import io.github.atengk.boot.ai.registry.AiModelRegistry;
import io.github.atengk.boot.ai.registry.EmbeddingModelRegistry;
import io.github.atengk.boot.core.util.JsonUtil;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.data.redis.core.StringRedisTemplate;

import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * {@link ExtAiCacheCoordinator} 本机注册表驱逐、集群 Pub/Sub 广播与自身回环过滤单元测试。
 *
 * @author Ateng
 * @since 2026-12-17
 */
class ExtAiCacheCoordinatorTest {

    @Test
    @DisplayName("模型与提示词变更驱逐本机注册表并广播，收到自身回环消息自动忽略，收到异机消息触发本机驱逐")
    void shouldEvictLocalAndFilterSelfLoopbackMessages() {
        AiModelRegistry modelRegistry = mock(AiModelRegistry.class);
        EmbeddingModelRegistry embeddingRegistry = mock(EmbeddingModelRegistry.class);
        PromptRegistry promptRegistry = mock(PromptRegistry.class);
        StringRedisTemplate redisTemplate = mock(StringRedisTemplate.class);

        ExtAiCacheCoordinator coordinator = new ExtAiCacheCoordinator(
                providerOf(modelRegistry),
                providerOf(embeddingRegistry),
                providerOf(promptRegistry),
                providerOf(redisTemplate)
        );

        coordinator.evictModelAfterCommit(1001L);
        verify(modelRegistry, times(1)).remove("m:1001");
        verify(embeddingRegistry, times(1)).remove("m:1001");
        verify(redisTemplate, times(1)).convertAndSend(eq(ExtAiCacheCoordinator.EVICT_TOPIC), anyString());

        // 自身实例回环消息不应二次触发 remove
        String selfMsg = JsonUtil.toJsonString(new ExtAiCacheCoordinator.AiEvictMessage(
                coordinator.getInstanceId(), "MODEL", 1001L, null, null, false
        ));
        coordinator.handleEvictMessage(selfMsg);
        verify(modelRegistry, times(1)).remove("m:1001");

        // 异机广播的提示词失效消息应精准失效租户作用域及平台共享全局作用域
        String remotePromptMsg = JsonUtil.toJsonString(new ExtAiCacheCoordinator.AiEvictMessage(
                "remote-node-99", "PROMPT", null, "0", "sys_summary", true
        ));
        coordinator.handleEvictMessage(remotePromptMsg);
        verify(promptRegistry, times(1)).invalidate("0", "sys_summary");
        verify(promptRegistry, times(1)).invalidate(null, "sys_summary");
        verify(redisTemplate, never()).convertAndSend(eq(ExtAiCacheCoordinator.EVICT_TOPIC), eq(remotePromptMsg));
    }

    @SuppressWarnings("unchecked")
    private static <T> ObjectProvider<T> providerOf(T instance) {
        ObjectProvider<T> provider = mock(ObjectProvider.class);
        when(provider.getIfAvailable()).thenReturn(instance);
        return provider;
    }
}
