package io.github.atengk.solid.ext.ai.env;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.context.properties.bind.Binder;
import org.springframework.boot.env.EnvironmentPostProcessor;
import org.springframework.core.Ordered;
import org.springframework.core.env.ConfigurableEnvironment;
import org.springframework.core.env.MapPropertySource;
import org.springframework.core.env.MutablePropertySources;
import org.springframework.util.StringUtils;

import java.util.LinkedHashMap;
import java.util.Map;

/**
 * {@code ext-ai} 与 {@code ateng-boot-ai} / {@code ateng-boot-milvus} / {@code ateng-boot-document} 底座联动及安全隔离环境后置处理器。
 * <p>
 * 1. 对称写入共享文档底座 {@code ateng.boot.document.enabled = ext.document.enabled || ext.ai.enabled}，并最高优先级锁死
 * {@code spring-el-enabled = false} 与 {@code spring-el-strict = false}，保障单裁 {@code ext-document} 时文档解析安全闭环；<br/>
 * 2. 最高优先级永久锁死 {@code ateng.boot.milvus.langchain4j.enabled = false}，阻止注册单集合主向量 Bean，全程由工厂动态管理；<br/>
 * 3. 在低优先级默认属性源中联动 AI/Milvus 总开关、关闭未使用的双写记忆/语义缓存/视觉增强/图/MCP，并对齐 Redis 前缀与 SSE 防缓冲配置。
 * </p>
 *
 * @author Ateng
 * @since 2026-12-17
 */
public class ExtAiEnvironmentPostProcessor implements EnvironmentPostProcessor, Ordered {

    /**
     * 与 {@code ext-document} 约定的共享低优先级默认属性源名称
     */
    public static final String SHARED_DOCUMENT_DEFAULTS_SOURCE_NAME = "atengSolidSharedDocumentDefaults";

    /**
     * 最高优先级文档安全基线属性源名称
     */
    public static final String DOCUMENT_SECURITY_BASELINE_SOURCE_NAME = "atengSolidDocumentSecurityBaseline";

    /**
     * 最高优先级 AI 隔离基线属性源名称（永久锁死全局 single-collection Milvus Bean）
     */
    public static final String AI_ISOLATION_BASELINE_SOURCE_NAME = "atengSolidAiIsolationBaseline";

    /**
     * AI 扩展低优先级默认属性源名称
     */
    public static final String AI_DEFAULTS_SOURCE_NAME = "atengSolidAiDefaults";

    /**
     * 执行优先级（低于文档与多语言默认，允许显式与共享基线统一生效）
     */
    public static final int ORDER = Ordered.LOWEST_PRECEDENCE - 18;

    static final String EXT_AI_ENABLED_KEY = "ateng.solid.ext.ai.enabled";
    static final String EXT_DOCUMENT_ENABLED_KEY = "ateng.solid.ext.document.enabled";
    static final String EXT_AI_VECTOR_MODE_KEY = "ateng.solid.ext.ai.vector-store.mode";
    static final String EXT_AI_CACHE_TTL_SECONDS_KEY = "ateng.solid.ext.ai.cache-ttl-seconds";

    static final String BOOT_DOCUMENT_ENABLED_KEY = "ateng.boot.document.enabled";
    static final String BOOT_WORD_SPRING_EL_ENABLED_KEY = "ateng.boot.document.word.spring-el-enabled";
    static final String BOOT_WORD_SPRING_EL_STRICT_KEY = "ateng.boot.document.word.spring-el-strict";
    static final String BOOT_DOCUMENT_MAX_SIZE_KEY = "ateng.boot.document.max-document-size";
    static final String BOOT_WORD_MIN_INFLATE_RATIO_KEY = "ateng.boot.document.word.min-inflate-ratio";
    static final String BOOT_WORD_MAX_ENTRY_SIZE_KEY = "ateng.boot.document.word.max-entry-size";
    static final String BOOT_WORD_MAX_ENTRY_COUNT_KEY = "ateng.boot.document.word.max-entry-count";

    static final String BOOT_MILVUS_LANGCHAIN4J_ENABLED_KEY = "ateng.boot.milvus.langchain4j.enabled";
    static final String BOOT_MILVUS_ENABLED_KEY = "ateng.boot.milvus.enabled";
    static final String BOOT_MILVUS_ONLY_WHEN_CONFIGURED_KEY = "ateng.boot.milvus.only-when-configured";

    static final String BOOT_AI_ENABLED_KEY = "ateng.boot.ai.enabled";
    static final String BOOT_AI_CHAT_MEMORY_ENABLED_KEY = "ateng.boot.ai.chat-memory.enabled";
    static final String BOOT_AI_EPISODIC_MEMORY_ENABLED_KEY = "ateng.boot.ai.episodic-memory.enabled";
    static final String BOOT_AI_CACHE_ENABLED_KEY = "ateng.boot.ai.cache.enabled";
    static final String BOOT_AI_MULTIMODAL_PARSER_ENABLED_KEY = "ateng.boot.ai.rag.parser.multimodal.enabled";
    static final String BOOT_AI_GRAPH_ENABLED_KEY = "ateng.boot.ai.graph.enabled";
    static final String BOOT_AI_MCP_ENABLED_KEY = "ateng.boot.ai.mcp.enabled";

    static final String BOOT_AI_QUOTA_ISOLATE_BY_MODEL_KEY = "ateng.boot.ai.quota.isolate-by-model";
    static final String BOOT_AI_QUOTA_KEY_PREFIX_KEY = "ateng.boot.ai.quota.key-prefix";
    static final String BOOT_AI_RATE_LIMIT_KEY_PREFIX_KEY = "ateng.boot.ai.rate-limit.key-prefix";
    static final String BOOT_AI_STREAMING_ANTI_BUFFERING_KEY = "ateng.boot.ai.streaming.anti-buffering-enabled";
    static final String BOOT_AI_STREAMING_DISABLE_PROXY_CACHE_KEY = "ateng.boot.ai.streaming.disable-proxy-cache";
    static final String BOOT_AI_RAG_MAX_DOCUMENT_SIZE_KEY = "ateng.boot.ai.rag.ingestion.max-document-size";
    static final String BOOT_AI_AUDIT_MASK_PII_KEY = "ateng.boot.ai.audit.mask-pii";
    static final String BOOT_AI_AUDIT_LOG_PAYLOAD_KEY = "ateng.boot.ai.audit.log-payload";
    static final String BOOT_AI_AUDIT_MAX_PAYLOAD_CHARS_KEY = "ateng.boot.ai.audit.max-payload-chars";
    static final String BOOT_AI_REGISTRY_TTL_KEY = "ateng.boot.ai.registry.ttl";
    static final String BOOT_AI_RAG_REGISTRY_TTL_KEY = "ateng.boot.ai.rag.registry.ttl";
    static final String BOOT_AI_PROMPT_CACHE_TTL_KEY = "ateng.boot.ai.prompt.cache-ttl";
    static final String BOOT_AI_PROMPT_CLUSTER_SYNC_TOPIC_KEY = "ateng.boot.ai.prompt.cluster-sync-topic";

    private static final String SOLID_REDIS_PREFIX_PROPERTY = "ateng.boot.redis.key-prefix";
    private static final String SOLID_REDIS_PREFIX_ENV = "SOLID_REDIS_KEY_PREFIX";
    private static final String DEFAULT_REDIS_PREFIX = "solid:";

    @Override
    public int getOrder() {
        return ORDER;
    }

    @Override
    public void postProcessEnvironment(ConfigurableEnvironment environment, SpringApplication application) {
        if (environment == null) {
            return;
        }
        MutablePropertySources propertySources = environment.getPropertySources();
        propertySources.remove(DOCUMENT_SECURITY_BASELINE_SOURCE_NAME);
        propertySources.remove(AI_ISOLATION_BASELINE_SOURCE_NAME);
        propertySources.remove(AI_DEFAULTS_SOURCE_NAME);

        // 1. 最高优先级物理锁死 Word 模板 SpringEL 与单集合 Milvus LangChain4j 主向量 Bean
        Map<String, Object> docSecurityBaseline = new LinkedHashMap<>(2);
        docSecurityBaseline.put(BOOT_WORD_SPRING_EL_ENABLED_KEY, false);
        docSecurityBaseline.put(BOOT_WORD_SPRING_EL_STRICT_KEY, false);
        propertySources.addFirst(new MapPropertySource(DOCUMENT_SECURITY_BASELINE_SOURCE_NAME, docSecurityBaseline));

        Map<String, Object> aiIsolationBaseline = new LinkedHashMap<>(2);
        aiIsolationBaseline.put(BOOT_MILVUS_LANGCHAIN4J_ENABLED_KEY, false);
        propertySources.addFirst(new MapPropertySource(AI_ISOLATION_BASELINE_SOURCE_NAME, aiIsolationBaseline));

        // 2. 与 ext-document 对称计算共享文档底座布尔 OR 开关，并保留既有的低优先级文档默认值
        boolean docOn = isTrue(environment, EXT_DOCUMENT_ENABLED_KEY);
        boolean aiOn = isTrue(environment, EXT_AI_ENABLED_KEY);

        Map<String, Object> sharedDocDefaults = new LinkedHashMap<>(16);
        var existingShared = propertySources.get(SHARED_DOCUMENT_DEFAULTS_SOURCE_NAME);
        if (existingShared instanceof MapPropertySource existingMapSource) {
            sharedDocDefaults.putAll(existingMapSource.getSource());
        }
        sharedDocDefaults.put(BOOT_DOCUMENT_ENABLED_KEY, docOn || aiOn);
        if (aiOn && !docOn) {
            sharedDocDefaults.putIfAbsent(BOOT_DOCUMENT_MAX_SIZE_KEY, "20971520B");
            sharedDocDefaults.putIfAbsent(BOOT_WORD_MIN_INFLATE_RATIO_KEY, 0.01d);
            sharedDocDefaults.putIfAbsent(BOOT_WORD_MAX_ENTRY_SIZE_KEY, "50MB");
            sharedDocDefaults.putIfAbsent(BOOT_WORD_MAX_ENTRY_COUNT_KEY, 10_000);
        }
        propertySources.remove(SHARED_DOCUMENT_DEFAULTS_SOURCE_NAME);
        propertySources.addLast(new MapPropertySource(SHARED_DOCUMENT_DEFAULTS_SOURCE_NAME, sharedDocDefaults));

        // 3. AI 与 Milvus 开关联动及底座收口默认值
        String vectorMode = readTrimmedText(environment, EXT_AI_VECTOR_MODE_KEY);
        boolean milvusOn = aiOn && "milvus".equalsIgnoreCase(vectorMode);

        Map<String, Object> aiDefaults = new LinkedHashMap<>(20);
        aiDefaults.put(BOOT_AI_ENABLED_KEY, aiOn);
        aiDefaults.put(BOOT_MILVUS_ENABLED_KEY, milvusOn);
        aiDefaults.put(BOOT_MILVUS_ONLY_WHEN_CONFIGURED_KEY, true);

        if (aiOn) {
            String redisPrefix = resolveNormalizedRedisPrefix(environment);
            int cacheTtlSeconds = readPositiveInt(environment, EXT_AI_CACHE_TTL_SECONDS_KEY, 60);

            aiDefaults.put(BOOT_AI_CHAT_MEMORY_ENABLED_KEY, false);
            aiDefaults.put(BOOT_AI_EPISODIC_MEMORY_ENABLED_KEY, false);
            aiDefaults.put(BOOT_AI_CACHE_ENABLED_KEY, false);
            aiDefaults.put(BOOT_AI_MULTIMODAL_PARSER_ENABLED_KEY, false);
            aiDefaults.put(BOOT_AI_GRAPH_ENABLED_KEY, false);
            aiDefaults.put(BOOT_AI_MCP_ENABLED_KEY, false);

            aiDefaults.put(BOOT_AI_QUOTA_ISOLATE_BY_MODEL_KEY, true);
            aiDefaults.put(BOOT_AI_QUOTA_KEY_PREFIX_KEY, redisPrefix + "ai:quota:");
            aiDefaults.put(BOOT_AI_RATE_LIMIT_KEY_PREFIX_KEY, redisPrefix + "ai:ratelimit:");
            aiDefaults.put(BOOT_AI_STREAMING_ANTI_BUFFERING_KEY, true);
            aiDefaults.put(BOOT_AI_STREAMING_DISABLE_PROXY_CACHE_KEY, true);
            aiDefaults.put(BOOT_AI_RAG_MAX_DOCUMENT_SIZE_KEY, "20MB");
            aiDefaults.put(BOOT_AI_AUDIT_MASK_PII_KEY, true);
            aiDefaults.put(BOOT_AI_AUDIT_LOG_PAYLOAD_KEY, false);
            aiDefaults.put(BOOT_AI_AUDIT_MAX_PAYLOAD_CHARS_KEY, 256);

            String ttlDuration = cacheTtlSeconds + "s";
            aiDefaults.put(BOOT_AI_REGISTRY_TTL_KEY, ttlDuration);
            aiDefaults.put(BOOT_AI_RAG_REGISTRY_TTL_KEY, ttlDuration);
            aiDefaults.put(BOOT_AI_PROMPT_CACHE_TTL_KEY, ttlDuration);
            aiDefaults.put(BOOT_AI_PROMPT_CLUSTER_SYNC_TOPIC_KEY, redisPrefix + "ai:prompt:invalidate");
        }

        propertySources.addLast(new MapPropertySource(AI_DEFAULTS_SOURCE_NAME, aiDefaults));
    }

    private static String resolveNormalizedRedisPrefix(ConfigurableEnvironment environment) {
        String prefix = readTrimmedText(environment, SOLID_REDIS_PREFIX_PROPERTY);
        if (prefix == null) {
            prefix = readTrimmedText(environment, SOLID_REDIS_PREFIX_ENV);
        }
        if (prefix == null) {
            return DEFAULT_REDIS_PREFIX;
        }
        return prefix.endsWith(":") ? prefix : prefix + ":";
    }

    private static boolean isTrue(ConfigurableEnvironment environment, String key) {
        try {
            return Boolean.TRUE.equals(Binder.get(environment).bind(key, Boolean.class).orElse(null));
        } catch (Exception ex) {
            String raw = environment.getProperty(key);
            return StringUtils.hasText(raw) && Boolean.parseBoolean(raw.trim());
        }
    }

    private static int readPositiveInt(ConfigurableEnvironment environment, String key, int fallback) {
        try {
            Integer bound = Binder.get(environment).bind(key, Integer.class).orElse(null);
            if (bound != null && bound > 0) {
                return bound;
            }
        } catch (Exception ignored) {
            String raw = environment.getProperty(key);
            if (StringUtils.hasText(raw)) {
                try {
                    int parsed = Integer.parseInt(raw.trim());
                    if (parsed > 0) {
                        return parsed;
                    }
                } catch (NumberFormatException ignoredAgain) {
                    return fallback;
                }
            }
        }
        return fallback;
    }

    private static String readTrimmedText(ConfigurableEnvironment environment, String key) {
        try {
            String bound = Binder.get(environment).bind(key, String.class).orElse(null);
            if (StringUtils.hasText(bound)) {
                return bound.trim();
            }
        } catch (Exception ignored) {
            String raw = environment.getProperty(key);
            if (StringUtils.hasText(raw)) {
                return raw.trim();
            }
        }
        return null;
    }
}
