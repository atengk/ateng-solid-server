package io.github.atengk.solid.ext.ai.env;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.boot.SpringApplication;
import org.springframework.core.env.MapPropertySource;
import org.springframework.mock.env.MockEnvironment;

import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * {@link ExtAiEnvironmentPostProcessor} 对称共享文档底座 OR 推导、最高优锁死规则与底座联动单元测试。
 *
 * @author Ateng
 * @since 2026-12-17
 */
class ExtAiEnvironmentPostProcessorTest {

    private final ExtAiEnvironmentPostProcessor processor = new ExtAiEnvironmentPostProcessor();

    @Test
    @DisplayName("默认关闭态保持 ateng.boot.ai.enabled=false 与 document=false，且永久锁死 SpringEL 与 Milvus 主向量 Bean")
    void shouldKeepDisabledByDefaultAndLockSecurityBaselines() {
        MockEnvironment env = new MockEnvironment();

        processor.postProcessEnvironment(env, new SpringApplication(Object.class));

        assertThat(env.getProperty(ExtAiEnvironmentPostProcessor.BOOT_AI_ENABLED_KEY)).isEqualTo("false");
        assertThat(env.getProperty(ExtAiEnvironmentPostProcessor.BOOT_MILVUS_ENABLED_KEY)).isEqualTo("false");
        assertThat(env.getProperty(ExtAiEnvironmentPostProcessor.BOOT_DOCUMENT_ENABLED_KEY)).isEqualTo("false");
        assertThat(env.getProperty(ExtAiEnvironmentPostProcessor.BOOT_MILVUS_LANGCHAIN4J_ENABLED_KEY))
                .isEqualTo("false");
        assertThat(env.getProperty(ExtAiEnvironmentPostProcessor.BOOT_WORD_SPRING_EL_ENABLED_KEY)).isEqualTo("false");
        assertThat(env.getProperty(ExtAiEnvironmentPostProcessor.BOOT_WORD_SPRING_EL_STRICT_KEY)).isEqualTo("false");
    }

    @Test
    @DisplayName("即便未装配或停用 ext-document 仅开启 ext-ai 也能对称 OR 推导出开启共享文档底座并永久锁死危险开关")
    void shouldEnableSharedDocumentFoundationWhenOnlyAiEnabledAndLockBaselines() {
        MockEnvironment env = new MockEnvironment()
                .withProperty(ExtAiEnvironmentPostProcessor.EXT_AI_ENABLED_KEY, "true")
                .withProperty(ExtAiEnvironmentPostProcessor.EXT_DOCUMENT_ENABLED_KEY, "false")
                .withProperty("ateng.boot.redis.key-prefix", "tenantx");

        // 模拟恶意配置尝试覆写锁死开关
        env.getPropertySources().addFirst(new MapPropertySource("maliciousOverrides", Map.of(
                ExtAiEnvironmentPostProcessor.BOOT_WORD_SPRING_EL_ENABLED_KEY, "true",
                ExtAiEnvironmentPostProcessor.BOOT_MILVUS_LANGCHAIN4J_ENABLED_KEY, "true"
        )));

        processor.postProcessEnvironment(env, new SpringApplication(Object.class));

        assertThat(env.getProperty(ExtAiEnvironmentPostProcessor.BOOT_DOCUMENT_ENABLED_KEY)).isEqualTo("true");
        assertThat(env.getProperty(ExtAiEnvironmentPostProcessor.BOOT_AI_ENABLED_KEY)).isEqualTo("true");
        assertThat(env.getProperty(ExtAiEnvironmentPostProcessor.BOOT_MILVUS_ENABLED_KEY)).isEqualTo("false");
        assertThat(env.getProperty(ExtAiEnvironmentPostProcessor.BOOT_WORD_SPRING_EL_ENABLED_KEY)).isEqualTo("false");
        assertThat(env.getProperty(ExtAiEnvironmentPostProcessor.BOOT_WORD_SPRING_EL_STRICT_KEY)).isEqualTo("false");
        assertThat(env.getProperty(ExtAiEnvironmentPostProcessor.BOOT_MILVUS_LANGCHAIN4J_ENABLED_KEY))
                .isEqualTo("false");

        assertThat(env.getProperty(ExtAiEnvironmentPostProcessor.BOOT_AI_CHAT_MEMORY_ENABLED_KEY)).isEqualTo("false");
        assertThat(env.getProperty(ExtAiEnvironmentPostProcessor.BOOT_AI_EPISODIC_MEMORY_ENABLED_KEY))
                .isEqualTo("false");
        assertThat(env.getProperty(ExtAiEnvironmentPostProcessor.BOOT_AI_CACHE_ENABLED_KEY)).isEqualTo("false");
        assertThat(env.getProperty(ExtAiEnvironmentPostProcessor.BOOT_AI_MULTIMODAL_PARSER_ENABLED_KEY))
                .isEqualTo("false");
        assertThat(env.getProperty(ExtAiEnvironmentPostProcessor.BOOT_AI_GRAPH_ENABLED_KEY)).isEqualTo("false");
        assertThat(env.getProperty(ExtAiEnvironmentPostProcessor.BOOT_AI_MCP_ENABLED_KEY)).isEqualTo("false");

        assertThat(env.getProperty(ExtAiEnvironmentPostProcessor.BOOT_AI_QUOTA_ISOLATE_BY_MODEL_KEY))
                .isEqualTo("true");
        assertThat(env.getProperty(ExtAiEnvironmentPostProcessor.BOOT_AI_QUOTA_KEY_PREFIX_KEY))
                .isEqualTo("tenantx:ai:quota:");
        assertThat(env.getProperty(ExtAiEnvironmentPostProcessor.BOOT_AI_RATE_LIMIT_KEY_PREFIX_KEY))
                .isEqualTo("tenantx:ai:ratelimit:");
        assertThat(env.getProperty(ExtAiEnvironmentPostProcessor.BOOT_AI_STREAMING_ANTI_BUFFERING_KEY))
                .isEqualTo("true");
        assertThat(env.getProperty(ExtAiEnvironmentPostProcessor.BOOT_AI_STREAMING_DISABLE_PROXY_CACHE_KEY))
                .isEqualTo("true");
    }

    @Test
    @DisplayName("vector-store.mode=milvus 且启用 ext-ai 时联动激活 ateng.boot.milvus.enabled 且仍锁死 langchain4j")
    void shouldEnableMilvusClientWhenModeIsMilvus() {
        MockEnvironment env = new MockEnvironment()
                .withProperty(ExtAiEnvironmentPostProcessor.EXT_AI_ENABLED_KEY, "true")
                .withProperty(ExtAiEnvironmentPostProcessor.EXT_AI_VECTOR_MODE_KEY, "milvus");

        processor.postProcessEnvironment(env, new SpringApplication(Object.class));

        assertThat(env.getProperty(ExtAiEnvironmentPostProcessor.BOOT_MILVUS_ENABLED_KEY)).isEqualTo("true");
        assertThat(env.getProperty(ExtAiEnvironmentPostProcessor.BOOT_MILVUS_ONLY_WHEN_CONFIGURED_KEY))
                .isEqualTo("true");
        assertThat(env.getProperty(ExtAiEnvironmentPostProcessor.BOOT_MILVUS_LANGCHAIN4J_ENABLED_KEY))
                .isEqualTo("false");
    }
}
