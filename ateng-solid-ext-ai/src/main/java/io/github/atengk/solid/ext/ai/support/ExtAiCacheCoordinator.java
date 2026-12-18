package io.github.atengk.solid.ext.ai.support;

import io.github.atengk.boot.ai.prompt.PromptRegistry;
import io.github.atengk.boot.ai.registry.AiModelRegistry;
import io.github.atengk.boot.ai.registry.EmbeddingModelRegistry;
import io.github.atengk.boot.core.util.JsonUtil;
import io.github.atengk.solid.ext.ai.provider.ExtAiModelProvider;
import io.github.atengk.solid.ext.ai.quota.ExtAiQuotaPolicyResolver;
import io.github.atengk.solid.ext.ai.rag.DbBoundedVectorIndexCache;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.util.StringUtils;

import java.util.UUID;

/**
 * AI 模型连接池回收与版本化提示词注册表热驱逐协调器（支持事务提交后驱动本机驱逐与 Redis Pub/Sub 跨节点广播并过滤自身回环）。
 *
 * @author Ateng
 * @since 2026-12-17
 */
@Slf4j
public class ExtAiCacheCoordinator {

    /**
     * Redis Pub/Sub 集群热驱逐频道名称
     */
    public static final String EVICT_TOPIC = "solid:ext:ai:evict";

    private static final String KIND_MODEL = "MODEL";
    private static final String KIND_PROMPT = "PROMPT";
    private static final String KIND_KB = "KB";
    private static final String KIND_QUOTA = "QUOTA";

    private final ObjectProvider<AiModelRegistry> aiModelRegistryProvider;
    private final ObjectProvider<EmbeddingModelRegistry> embeddingModelRegistryProvider;
    private final ObjectProvider<PromptRegistry> promptRegistryProvider;
    private final ObjectProvider<StringRedisTemplate> redisTemplateProvider;
    private final ObjectProvider<DbBoundedVectorIndexCache> kbIndexCacheProvider;
    private final ObjectProvider<ExtAiQuotaPolicyResolver> quotaPolicyResolverProvider;
    private final String instanceId = UUID.randomUUID().toString();

    /**
     * 向后兼容 4 参数构造方法（未装配知识库缓存提供者时仅驱逐模型与提示词注册表）。
     */
    public ExtAiCacheCoordinator(
            ObjectProvider<AiModelRegistry> aiModelRegistryProvider,
            ObjectProvider<EmbeddingModelRegistry> embeddingModelRegistryProvider,
            ObjectProvider<PromptRegistry> promptRegistryProvider,
            ObjectProvider<StringRedisTemplate> redisTemplateProvider
    ) {
        this(
                aiModelRegistryProvider,
                embeddingModelRegistryProvider,
                promptRegistryProvider,
                redisTemplateProvider,
                null,
                null
        );
    }

    /**
     * 向后兼容 5 参数构造方法（未装配配额策略缓存提供者时仅驱逐模型、提示词与知识库缓存）。
     */
    public ExtAiCacheCoordinator(
            ObjectProvider<AiModelRegistry> aiModelRegistryProvider,
            ObjectProvider<EmbeddingModelRegistry> embeddingModelRegistryProvider,
            ObjectProvider<PromptRegistry> promptRegistryProvider,
            ObjectProvider<StringRedisTemplate> redisTemplateProvider,
            ObjectProvider<DbBoundedVectorIndexCache> kbIndexCacheProvider
    ) {
        this(
                aiModelRegistryProvider,
                embeddingModelRegistryProvider,
                promptRegistryProvider,
                redisTemplateProvider,
                kbIndexCacheProvider,
                null
        );
    }

    public ExtAiCacheCoordinator(
            ObjectProvider<AiModelRegistry> aiModelRegistryProvider,
            ObjectProvider<EmbeddingModelRegistry> embeddingModelRegistryProvider,
            ObjectProvider<PromptRegistry> promptRegistryProvider,
            ObjectProvider<StringRedisTemplate> redisTemplateProvider,
            ObjectProvider<DbBoundedVectorIndexCache> kbIndexCacheProvider,
            ObjectProvider<ExtAiQuotaPolicyResolver> quotaPolicyResolverProvider
    ) {
        this.aiModelRegistryProvider = aiModelRegistryProvider;
        this.embeddingModelRegistryProvider = embeddingModelRegistryProvider;
        this.promptRegistryProvider = promptRegistryProvider;
        this.redisTemplateProvider = redisTemplateProvider;
        this.kbIndexCacheProvider = kbIndexCacheProvider;
        this.quotaPolicyResolverProvider = quotaPolicyResolverProvider;
    }

    /**
     * 在当前事务提交后（无活跃事务时立即）驱逐指定模型在本机及全集群注册表缓存，并触发底层 {@code OkHttpClient} 连接池关闭回收。
     *
     * @param modelId 模型主键
     */
    public void evictModelAfterCommit(Long modelId) {
        if (modelId == null) {
            return;
        }
        runAfterCommit(() -> {
            evictModelLocalOnly(modelId);
            publish(new AiEvictMessage(instanceId, KIND_MODEL, modelId, null, null, false));
        });
    }

    /**
     * 在当前事务提交后（无活跃事务时立即）刷新提示词注册表并向全集群广播失效通知。
     *
     * @param scope          所属作用域（租户 ID 字符串）
     * @param promptCode     提示词编码
     * @param platformShared 是否平台共享（为 {@code true} 时同步失效全局共享域）
     */
    public void evictPromptAfterCommit(String scope, String promptCode, boolean platformShared) {
        if (!StringUtils.hasText(promptCode)) {
            return;
        }
        runAfterCommit(() -> {
            evictPromptLocalOnly(scope, promptCode, platformShared);
            publish(new AiEvictMessage(instanceId, KIND_PROMPT, null, scope, promptCode, platformShared));
        });
    }

    /**
     * 在当前事务提交后（无活跃事务时立即）驱逐本机及全集群指定知识库的内存向量与 BM25 分片缓存。
     *
     * @param tenantId 所属租户主键
     * @param kbId     知识库主键
     */
    public void evictKbAfterCommit(Long tenantId, Long kbId) {
        if (tenantId == null || kbId == null) {
            return;
        }
        runAfterCommit(() -> {
            evictKbLocalOnly(tenantId, kbId);
            publish(new AiEvictMessage(instanceId, KIND_KB, null, null, null, false, tenantId, kbId));
        });
    }

    /**
     * 在当前事务提交后（无活跃事务时立即）驱逐本机及全集群目标租户的配额策略缓存。
     *
     * @param tenantId 所属租户主键
     */
    public void evictQuotaAfterCommit(Long tenantId) {
        if (tenantId == null) {
            return;
        }
        runAfterCommit(() -> {
            evictQuotaLocalOnly(tenantId);
            publish(new AiEvictMessage(instanceId, KIND_QUOTA, null, null, null, false, tenantId, null));
        });
    }

    /**
     * 处理来自 Redis Pub/Sub 的跨节点驱逐消息（自动跳过自身实例发出的回环消息）。
     *
     * @param rawJson Pub/Sub JSON 消息体
     */
    public void handleEvictMessage(String rawJson) {
        if (!StringUtils.hasText(rawJson)) {
            return;
        }
        try {
            AiEvictMessage msg = JsonUtil.parseObject(rawJson, AiEvictMessage.class);
            if (msg == null || instanceId.equals(msg.instanceId())) {
                return;
            }
            if (KIND_MODEL.equals(msg.kind()) && msg.modelId() != null) {
                evictModelLocalOnly(msg.modelId());
            } else if (KIND_PROMPT.equals(msg.kind()) && StringUtils.hasText(msg.promptCode())) {
                evictPromptLocalOnly(msg.scope(), msg.promptCode(), msg.platformShared());
            } else if (KIND_KB.equals(msg.kind()) && msg.tenantId() != null && msg.kbId() != null) {
                evictKbLocalOnly(msg.tenantId(), msg.kbId());
            } else if (KIND_QUOTA.equals(msg.kind()) && msg.tenantId() != null) {
                evictQuotaLocalOnly(msg.tenantId());
            }
        } catch (Exception ex) {
            log.warn("解析 AI 集群热驱逐消息失败: payload={}, error={}", rawJson, ex.getMessage());
        }
    }

    String getInstanceId() {
        return instanceId;
    }

    private void runAfterCommit(Runnable action) {
        if (TransactionSynchronizationManager.isSynchronizationActive()) {
            TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
                @Override
                public void afterCommit() {
                    action.run();
                }
            });
            return;
        }
        action.run();
    }

    private void evictModelLocalOnly(Long modelId) {
        String key = ExtAiModelProvider.registryKey(modelId);
        AiModelRegistry modelRegistry = aiModelRegistryProvider != null
                ? aiModelRegistryProvider.getIfAvailable()
                : null;
        if (modelRegistry != null) {
            modelRegistry.remove(key);
        }
        EmbeddingModelRegistry embeddingRegistry = embeddingModelRegistryProvider != null
                ? embeddingModelRegistryProvider.getIfAvailable()
                : null;
        if (embeddingRegistry != null) {
            embeddingRegistry.remove(key);
        }
    }

    private void evictPromptLocalOnly(String scope, String promptCode, boolean platformShared) {
        PromptRegistry registry = promptRegistryProvider != null ? promptRegistryProvider.getIfAvailable() : null;
        if (registry == null) {
            return;
        }
        // PromptRegistry 默认 cacheTtl=ZERO 时不触发 miss 自动回源；必须直接 refresh 从数据库重加载最新激活版本
        if (StringUtils.hasText(scope)) {
            registry.refresh(scope, promptCode);
        }
        if (platformShared || "0".equals(scope)) {
            registry.refresh(null, promptCode);
        }
    }

    private void evictKbLocalOnly(Long tenantId, Long kbId) {
        DbBoundedVectorIndexCache kbCache = kbIndexCacheProvider != null
                ? kbIndexCacheProvider.getIfAvailable()
                : null;
        if (kbCache != null) {
            kbCache.evictKb(tenantId, kbId);
        }
    }

    private void evictQuotaLocalOnly(Long tenantId) {
        ExtAiQuotaPolicyResolver resolver = quotaPolicyResolverProvider != null
                ? quotaPolicyResolverProvider.getIfAvailable()
                : null;
        if (resolver != null) {
            resolver.evictTenant(tenantId);
        }
    }

    private void publish(AiEvictMessage message) {
        StringRedisTemplate redisTemplate = redisTemplateProvider != null
                ? redisTemplateProvider.getIfAvailable()
                : null;
        if (redisTemplate == null) {
            return;
        }
        try {
            redisTemplate.convertAndSend(EVICT_TOPIC, JsonUtil.toJsonString(message));
        } catch (Exception ex) {
            log.warn("广播 AI 集群热驱逐消息失败: kind={}, error={}", message.kind(), ex.getMessage());
        }
    }

    /**
     * 跨节点 AI 注册表与知识库分片缓存热驱逐消息载荷。
     *
     * @param instanceId     发送节点实例标识
     * @param kind           驱逐类型（MODEL / PROMPT / KB）
     * @param modelId        模型主键
     * @param scope          提示词作用域
     * @param promptCode     提示词编码
     * @param platformShared 是否同步失效平台共享全局域
     * @param tenantId       知识库所属租户主键
     * @param kbId           知识库主键
     */
    public record AiEvictMessage(
            String instanceId,
            String kind,
            Long modelId,
            String scope,
            String promptCode,
            boolean platformShared,
            Long tenantId,
            Long kbId
    ) {

        /**
         * 向后兼容 6 参数构造器（用于模型与提示词驱逐事件）。
         */
        public AiEvictMessage(
                String instanceId,
                String kind,
                Long modelId,
                String scope,
                String promptCode,
                boolean platformShared
        ) {
            this(instanceId, kind, modelId, scope, promptCode, platformShared, null, null);
        }
    }
}
