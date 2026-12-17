package io.github.atengk.solid.ext.ai.autoconfigure;

import com.fasterxml.jackson.databind.ObjectMapper;
import io.github.atengk.boot.ai.prompt.PromptProvider;
import io.github.atengk.boot.ai.prompt.PromptRegistry;
import io.github.atengk.boot.ai.registry.AiModelProvider;
import io.github.atengk.boot.ai.registry.AiModelRegistry;
import io.github.atengk.boot.ai.registry.EmbeddingModelProvider;
import io.github.atengk.boot.ai.registry.EmbeddingModelRegistry;
import io.github.atengk.boot.flyway.spi.FlywayModuleRegistration;
import io.github.atengk.boot.milvus.properties.AtengMilvusProperties;
import io.github.atengk.boot.mybatisplus.properties.MybatisPlusProperties;
import io.github.atengk.solid.common.properties.SolidTenantProperties;
import io.github.atengk.solid.common.spi.extension.ExtensionFlywayConventions;
import io.github.atengk.solid.common.spi.extension.SolidExtensionDescriptor;
import io.github.atengk.solid.ext.ai.controller.AiModelController;
import io.github.atengk.solid.ext.ai.controller.AiPromptController;
import io.github.atengk.solid.ext.ai.controller.AiWebOperatorResolver;
import io.github.atengk.solid.ext.ai.guard.ExtAiProdFailFastGuard;
import io.github.atengk.solid.ext.ai.mapper.ExtAiModelMapper;
import io.github.atengk.solid.ext.ai.mapper.ExtAiPromptMapper;
import io.github.atengk.solid.ext.ai.properties.SolidExtAiProperties;
import io.github.atengk.solid.ext.ai.provider.ExtAiEmbeddingModelProvider;
import io.github.atengk.solid.ext.ai.provider.ExtAiModelProvider;
import io.github.atengk.solid.ext.ai.provider.ExtAiPromptProvider;
import io.github.atengk.solid.ext.ai.service.AiModelProbeExecutor;
import io.github.atengk.solid.ext.ai.service.AiModelService;
import io.github.atengk.solid.ext.ai.service.AiPromptService;
import io.github.atengk.solid.ext.ai.support.AiEndpointSsrfGuard;
import io.github.atengk.solid.ext.ai.support.AiModelSecretCodec;
import io.github.atengk.solid.ext.ai.support.ExtAiCacheCoordinator;
import io.github.atengk.solid.ext.ai.support.ExtAiCacheEvictRegistrar;
import io.github.atengk.solid.system.api.service.RemoteExtensionService;
import org.mybatis.spring.annotation.MapperScan;
import org.springframework.beans.factory.ListableBeanFactory;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnClass;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Import;
import org.springframework.core.env.Environment;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.listener.RedisMessageListenerContainer;

/**
 * {@code ext-ai} AI 知识库与企业助手扩展自动装配入口。
 * <p>
 * 仅在 {@code ateng.solid.ext.ai.enabled=true} 时激活，注册双库 Flyway {@code ext_ai}（顺位 {@code 220}）、
 * 扩展元数据描述符（{@code id = "ai"}、{@code exposeBeforeLogin = false}、{@code isTenantPackageGated = true}）、
 * 生产四项 Fail-Fast 守卫、模型加密托管与单表多行版本化提示词引擎及 B82 注册表协同提供者。
 * </p>
 *
 * @author Ateng
 * @since 2026-12-17
 */
@AutoConfiguration(
        beforeName = {
                "io.github.atengk.solid.common.autoconfigure.AiCommonAutoConfiguration",
                "io.github.atengk.boot.ai.autoconfigure.AtengAiAutoConfiguration",
                "io.github.atengk.boot.ai.autoconfigure.AtengAiRagAutoConfiguration"
        },
        afterName = {
                "com.baomidou.mybatisplus.autoconfigure.MybatisPlusAutoConfiguration"
        }
)
@ConditionalOnProperty(prefix = "ateng.solid.ext.ai", name = "enabled", havingValue = "true")
@EnableConfigurationProperties(SolidExtAiProperties.class)
@MapperScan("io.github.atengk.solid.ext.ai.mapper")
@Import({
        AiModelController.class,
        AiPromptController.class
})
public class ExtAiAutoConfiguration {

    /**
     * 扩展唯一标识
     */
    public static final String EXTENSION_ID = "ai";

    /**
     * AI 中心独立 Flyway 迁移顺位（220）
     */
    public static final int AI_FLYWAY_ORDER = ExtensionFlywayConventions.DEFAULT_MODULE_ORDER + 120;

    /**
     * 注册 AI 中心双库独立 Flyway 迁移模块。
     *
     * @return {@link FlywayModuleRegistration}
     */
    @Bean
    @ConditionalOnClass(FlywayModuleRegistration.class)
    public FlywayModuleRegistration extAiFlywayRegistration() {
        return FlywayModuleRegistration.builder(ExtensionFlywayConventions.moduleName(EXTENSION_ID))
                .locations(ExtensionFlywayConventions.migrationLocation(EXTENSION_ID))
                .table(ExtensionFlywayConventions.historyTableName(EXTENSION_ID))
                .baselineOnMigrate(true)
                .baselineVersion(ExtensionFlywayConventions.DEFAULT_BASELINE_VERSION)
                .order(AI_FLYWAY_ORDER)
                .build();
    }

    /**
     * 注册 AI 中心扩展描述符（登录前零暴露、双形态前端可见并受租户套餐门控）。
     *
     * @return {@link SolidExtensionDescriptor}
     */
    @Bean
    @ConditionalOnMissingBean(name = "extAiDescriptor")
    public SolidExtensionDescriptor extAiDescriptor() {
        return new SolidExtensionDescriptor() {
            @Override
            public String getExtensionId() {
                return EXTENSION_ID;
            }

            @Override
            public boolean exposeBeforeLogin() {
                return false;
            }

            @Override
            public boolean isMonolithOnlyForFrontend() {
                return false;
            }

            @Override
            public boolean isTenantPackageGated() {
                return true;
            }
        };
    }

    @Bean
    @ConditionalOnMissingBean
    public ExtAiProdFailFastGuard extAiProdFailFastGuard(
            SolidExtAiProperties properties,
            Environment environment,
            ListableBeanFactory beanFactory,
            ObjectProvider<MybatisPlusProperties> mybatisPlusPropertiesProvider,
            ObjectProvider<AtengMilvusProperties> milvusPropertiesProvider
    ) {
        return new ExtAiProdFailFastGuard(
                properties, environment, beanFactory, mybatisPlusPropertiesProvider, milvusPropertiesProvider
        );
    }

    @Bean
    @ConditionalOnMissingBean
    public AiEndpointSsrfGuard aiEndpointSsrfGuard(SolidExtAiProperties properties, Environment environment) {
        return new AiEndpointSsrfGuard(properties, environment);
    }

    @Bean
    @ConditionalOnMissingBean
    public AiModelSecretCodec aiModelSecretCodec(ObjectMapper objectMapper) {
        return new AiModelSecretCodec(objectMapper);
    }

    @Bean
    @ConditionalOnMissingBean
    public AiWebOperatorResolver aiWebOperatorResolver(
            ObjectProvider<SolidTenantProperties> tenantPropertiesProvider,
            ObjectProvider<RemoteExtensionService> remoteExtensionServiceProvider
    ) {
        return new AiWebOperatorResolver(tenantPropertiesProvider, remoteExtensionServiceProvider);
    }

    @Bean
    @ConditionalOnMissingBean
    public ExtAiCacheCoordinator extAiCacheCoordinator(
            ObjectProvider<AiModelRegistry> aiModelRegistryProvider,
            ObjectProvider<EmbeddingModelRegistry> embeddingModelRegistryProvider,
            ObjectProvider<PromptRegistry> promptRegistryProvider,
            ObjectProvider<StringRedisTemplate> stringRedisTemplateProvider
    ) {
        return new ExtAiCacheCoordinator(
                aiModelRegistryProvider,
                embeddingModelRegistryProvider,
                promptRegistryProvider,
                stringRedisTemplateProvider
        );
    }

    @Bean
    @ConditionalOnMissingBean(name = "extAiModelProvider")
    public AiModelProvider extAiModelProvider(
            ExtAiModelMapper modelMapper,
            AiEndpointSsrfGuard ssrfGuard,
            AiModelSecretCodec secretCodec
    ) {
        return new ExtAiModelProvider(modelMapper, ssrfGuard, secretCodec);
    }

    @Bean
    @ConditionalOnMissingBean(name = "extAiEmbeddingModelProvider")
    public EmbeddingModelProvider extAiEmbeddingModelProvider(
            ExtAiModelMapper modelMapper,
            AiEndpointSsrfGuard ssrfGuard,
            AiModelSecretCodec secretCodec
    ) {
        return new ExtAiEmbeddingModelProvider(modelMapper, ssrfGuard, secretCodec);
    }

    @Bean
    @ConditionalOnMissingBean(name = "extAiPromptProvider")
    public PromptProvider extAiPromptProvider(ExtAiPromptMapper promptMapper) {
        return new ExtAiPromptProvider(promptMapper);
    }

    @Bean
    @ConditionalOnMissingBean
    public AiModelProbeExecutor aiModelProbeExecutor(AiModelSecretCodec secretCodec) {
        return new AiModelProbeExecutor(secretCodec);
    }

    @Bean
    @ConditionalOnMissingBean
    public AiModelService aiModelService(
            ExtAiModelMapper modelMapper,
            AiEndpointSsrfGuard ssrfGuard,
            AiModelSecretCodec secretCodec,
            AiModelProbeExecutor probeExecutor,
            ExtAiCacheCoordinator cacheCoordinator,
            SolidExtAiProperties properties
    ) {
        return new AiModelService(
                modelMapper, ssrfGuard, secretCodec, probeExecutor, cacheCoordinator, properties
        );
    }

    @Bean
    @ConditionalOnMissingBean
    public AiPromptService aiPromptService(
            ExtAiPromptMapper promptMapper,
            ObjectMapper objectMapper,
            ExtAiCacheCoordinator cacheCoordinator
    ) {
        return new AiPromptService(promptMapper, objectMapper, cacheCoordinator);
    }

    /**
     * 可选 Redis Pub/Sub 跨实例模型与提示词热驱逐订阅装配。
     */
    @Configuration(proxyBeanMethods = false)
    @ConditionalOnClass(name = "org.springframework.data.redis.listener.RedisMessageListenerContainer")
    @ConditionalOnBean(type = "org.springframework.data.redis.listener.RedisMessageListenerContainer")
    @ConditionalOnProperty(prefix = "ateng.solid.ext.ai", name = "enabled", havingValue = "true")
    static class RedisAiEvictSubscriptionConfiguration {

        @Bean
        @ConditionalOnMissingBean
        public ExtAiCacheEvictRegistrar extAiCacheEvictRegistrar(
                ObjectProvider<RedisMessageListenerContainer> containerProvider,
                ExtAiCacheCoordinator cacheCoordinator
        ) {
            return new ExtAiCacheEvictRegistrar(containerProvider, cacheCoordinator);
        }
    }
}
