package io.github.atengk.solid.ext.ai.autoconfigure;

import com.fasterxml.jackson.databind.ObjectMapper;
import io.github.atengk.boot.ai.guardrail.AiGuardrail;
import io.github.atengk.boot.ai.observability.AiAuditLogHandler;
import io.github.atengk.boot.ai.properties.AtengAiProperties;
import io.github.atengk.boot.ai.properties.AtengAiQuotaProperties;
import io.github.atengk.boot.ai.properties.AtengAiStreamingProperties;
import io.github.atengk.boot.ai.prompt.PromptProvider;
import io.github.atengk.boot.ai.prompt.PromptRegistry;
import io.github.atengk.boot.ai.quota.AiQuotaChecker;
import io.github.atengk.boot.ai.quota.AiQuotaPolicyResolver;
import io.github.atengk.boot.ai.quota.AiUsageSettlementListener;
import io.github.atengk.boot.ai.ratelimit.AiRateLimiter;
import io.github.atengk.boot.ai.registry.AiModelProvider;
import io.github.atengk.boot.ai.registry.AiModelRegistry;
import io.github.atengk.boot.ai.registry.EmbeddingModelProvider;
import io.github.atengk.boot.ai.registry.EmbeddingModelRegistry;
import io.github.atengk.boot.ai.streaming.ActiveStreamRegistry;
import io.github.atengk.boot.core.context.AsyncContext;
import io.github.atengk.boot.flyway.spi.FlywayModuleRegistration;
import io.github.atengk.boot.milvus.langchain4j.MilvusEmbeddingStoreFactory;
import io.github.atengk.boot.milvus.properties.AtengMilvusProperties;
import io.github.atengk.boot.mybatisplus.properties.MybatisPlusProperties;
import io.github.atengk.boot.storage.properties.StorageProperties;
import io.github.atengk.boot.storage.template.StorageOperations;
import io.github.atengk.solid.common.properties.SolidTenantProperties;
import io.github.atengk.solid.common.spi.ai.SolidAiService;
import io.github.atengk.solid.common.spi.extension.ExtensionFlywayConventions;
import io.github.atengk.solid.common.spi.extension.SolidExtensionDescriptor;
import io.github.atengk.solid.ext.ai.audit.AiAuditService;
import io.github.atengk.solid.ext.ai.audit.ExtAiAuditLogHandler;
import io.github.atengk.solid.ext.ai.controller.AiAssistantController;
import io.github.atengk.solid.ext.ai.controller.AiAuditController;
import io.github.atengk.solid.ext.ai.controller.AiChatController;
import io.github.atengk.solid.ext.ai.controller.AiKbController;
import io.github.atengk.solid.ext.ai.controller.AiKbDocController;
import io.github.atengk.solid.ext.ai.controller.AiModelController;
import io.github.atengk.solid.ext.ai.controller.AiPromptController;
import io.github.atengk.solid.ext.ai.controller.AiQuotaController;
import io.github.atengk.solid.ext.ai.controller.AiSessionController;
import io.github.atengk.solid.ext.ai.controller.AiWebOperatorResolver;
import io.github.atengk.solid.ext.ai.engine.AiStreamCancelCoordinator;
import io.github.atengk.solid.ext.ai.engine.AiStreamOwnershipStore;
import io.github.atengk.solid.ext.ai.engine.ExtAiStreamCancelRegistrar;
import io.github.atengk.solid.ext.ai.engine.InMemoryAiStreamOwnershipStore;
import io.github.atengk.solid.ext.ai.engine.RedisAiStreamOwnershipStore;
import io.github.atengk.solid.ext.ai.guard.ExtAiProdFailFastGuard;
import io.github.atengk.solid.ext.ai.listener.ExtAiUserDeletedListener;
import io.github.atengk.solid.ext.ai.mapper.ExtAiAssistantMapper;
import io.github.atengk.solid.ext.ai.mapper.ExtAiAuditLogMapper;
import io.github.atengk.solid.ext.ai.mapper.ExtAiKbChunkMapper;
import io.github.atengk.solid.ext.ai.mapper.ExtAiKbDocMapper;
import io.github.atengk.solid.ext.ai.mapper.ExtAiKbMapper;
import io.github.atengk.solid.ext.ai.mapper.ExtAiMessageMapper;
import io.github.atengk.solid.ext.ai.mapper.ExtAiModelMapper;
import io.github.atengk.solid.ext.ai.mapper.ExtAiPromptMapper;
import io.github.atengk.solid.ext.ai.mapper.ExtAiQuotaPolicyMapper;
import io.github.atengk.solid.ext.ai.mapper.ExtAiSessionMapper;
import io.github.atengk.solid.ext.ai.properties.SolidExtAiProperties;
import io.github.atengk.solid.ext.ai.provider.ExtAiEmbeddingModelProvider;
import io.github.atengk.solid.ext.ai.provider.ExtAiModelProvider;
import io.github.atengk.solid.ext.ai.provider.ExtAiPromptProvider;
import io.github.atengk.solid.ext.ai.quota.AiQuotaEnforcementService;
import io.github.atengk.solid.ext.ai.quota.ExtAiInMemoryQuotaChecker;
import io.github.atengk.solid.ext.ai.quota.ExtAiQuotaPolicyResolver;
import io.github.atengk.solid.ext.ai.quota.ExtAiRedisQuotaChecker;
import io.github.atengk.solid.ext.ai.quota.ExtAiUsageSettlementListener;
import io.github.atengk.solid.ext.ai.rag.AiKbDocumentParserAndSplitter;
import io.github.atengk.solid.ext.ai.rag.AiKbIngestionExecutor;
import io.github.atengk.solid.ext.ai.rag.AiRagRetrievalService;
import io.github.atengk.solid.ext.ai.rag.DbBoundedVectorIndexCache;
import io.github.atengk.solid.ext.ai.rag.MilvusKbVectorStoreAdapter;
import io.github.atengk.solid.ext.ai.scheduler.AiAuditAndTmpCleanupScheduler;
import io.github.atengk.solid.ext.ai.scheduler.AiKbLeaseOrphanScheduler;
import io.github.atengk.solid.ext.ai.service.AiAssistantService;
import io.github.atengk.solid.ext.ai.service.AiChatStreamService;
import io.github.atengk.solid.ext.ai.service.AiConversationHelper;
import io.github.atengk.solid.ext.ai.service.AiKbDocService;
import io.github.atengk.solid.ext.ai.service.AiKbService;
import io.github.atengk.solid.ext.ai.service.AiKbUploadService;
import io.github.atengk.solid.ext.ai.service.AiModelProbeExecutor;
import io.github.atengk.solid.ext.ai.service.AiModelService;
import io.github.atengk.solid.ext.ai.service.AiPromptService;
import io.github.atengk.solid.ext.ai.service.AiSessionService;
import io.github.atengk.solid.ext.ai.service.SolidAiServiceImpl;
import io.github.atengk.solid.ext.ai.session.AiUploadSessionStore;
import io.github.atengk.solid.ext.ai.session.InMemoryAiUploadSessionStore;
import io.github.atengk.solid.ext.ai.session.RedisAiUploadSessionStore;
import io.github.atengk.solid.ext.ai.support.AiEndpointSsrfGuard;
import io.github.atengk.solid.ext.ai.support.AiKbDocSecurityGuard;
import io.github.atengk.solid.ext.ai.support.AiModelSecretCodec;
import io.github.atengk.solid.ext.ai.support.AiVisibilityEvaluator;
import io.github.atengk.solid.ext.ai.support.ExtAiCacheCoordinator;
import io.github.atengk.solid.ext.ai.support.ExtAiCacheEvictRegistrar;
import io.github.atengk.solid.system.api.service.RemoteExtensionService;
import io.github.atengk.solid.system.api.service.RemotePermissionService;
import io.github.atengk.solid.system.api.service.RemoteRecipientService;
import org.mybatis.spring.annotation.MapperScan;
import org.springframework.beans.factory.ListableBeanFactory;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Qualifier;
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
import org.springframework.scheduling.annotation.EnableScheduling;
import org.springframework.scheduling.concurrent.ThreadPoolTaskExecutor;

import java.time.Clock;
import java.util.List;
import java.util.concurrent.ThreadPoolExecutor;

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
                "com.baomidou.mybatisplus.autoconfigure.MybatisPlusAutoConfiguration",
                "org.springframework.boot.autoconfigure.data.redis.RedisAutoConfiguration"
        }
)
@ConditionalOnProperty(prefix = "ateng.solid.ext.ai", name = "enabled", havingValue = "true")
@EnableConfigurationProperties(SolidExtAiProperties.class)
@MapperScan("io.github.atengk.solid.ext.ai.mapper")
@Import({
        AiModelController.class,
        AiPromptController.class,
        AiKbController.class,
        AiKbDocController.class,
        AiAssistantController.class,
        AiSessionController.class,
        AiChatController.class,
        AiQuotaController.class,
        AiAuditController.class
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
            ObjectProvider<StringRedisTemplate> stringRedisTemplateProvider,
            ObjectProvider<DbBoundedVectorIndexCache> kbIndexCacheProvider,
            ObjectProvider<ExtAiQuotaPolicyResolver> quotaPolicyResolverProvider
    ) {
        return new ExtAiCacheCoordinator(
                aiModelRegistryProvider,
                embeddingModelRegistryProvider,
                promptRegistryProvider,
                stringRedisTemplateProvider,
                kbIndexCacheProvider,
                quotaPolicyResolverProvider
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
            SolidExtAiProperties properties,
            ObjectProvider<AiAuditService> auditServiceProvider
    ) {
        return new AiModelService(
                modelMapper, ssrfGuard, secretCodec, probeExecutor, cacheCoordinator, properties, auditServiceProvider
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

    @Bean
    @ConditionalOnMissingBean
    public AiKbDocSecurityGuard aiKbDocSecurityGuard() {
        return new AiKbDocSecurityGuard();
    }

    @Bean
    @ConditionalOnMissingBean
    public AiVisibilityEvaluator aiVisibilityEvaluator(
            ObjectProvider<RemoteRecipientService> recipientServiceProvider,
            ObjectProvider<RemotePermissionService> permissionServiceProvider
    ) {
        return new AiVisibilityEvaluator(recipientServiceProvider, permissionServiceProvider);
    }

    @Bean
    @ConditionalOnMissingBean
    public DbBoundedVectorIndexCache dbBoundedVectorIndexCache(
            ExtAiKbChunkMapper chunkMapper,
            ExtAiKbDocMapper docMapper,
            SolidExtAiProperties properties,
            ObjectMapper objectMapper
    ) {
        return new DbBoundedVectorIndexCache(chunkMapper, docMapper, properties, objectMapper);
    }

    @Bean
    @ConditionalOnMissingBean
    public MilvusKbVectorStoreAdapter milvusKbVectorStoreAdapter(
            SolidExtAiProperties properties,
            ObjectProvider<MilvusEmbeddingStoreFactory> milvusStoreFactoryProvider
    ) {
        return new MilvusKbVectorStoreAdapter(properties, milvusStoreFactoryProvider);
    }

    @Bean
    @ConditionalOnMissingBean
    public AiKbDocumentParserAndSplitter aiKbDocumentParserAndSplitter() {
        return new AiKbDocumentParserAndSplitter();
    }

    @Bean("extAiIngestExecutor")
    @ConditionalOnMissingBean(name = "extAiIngestExecutor")
    public ThreadPoolTaskExecutor extAiIngestExecutor(SolidExtAiProperties properties) {
        int core = properties != null && properties.getIngest() != null && properties.getIngest().getCorePoolSize() > 0
                ? properties.getIngest().getCorePoolSize()
                : 2;
        int max = properties != null && properties.getIngest() != null && properties.getIngest().getMaxPoolSize() >= core
                ? properties.getIngest().getMaxPoolSize()
                : Math.max(core, 4);
        int queue = properties != null && properties.getIngest() != null && properties.getIngest().getQueueCapacity() > 0
                ? properties.getIngest().getQueueCapacity()
                : 64;

        ThreadPoolTaskExecutor executor = new ThreadPoolTaskExecutor();
        executor.setCorePoolSize(core);
        executor.setMaxPoolSize(max);
        executor.setQueueCapacity(queue);
        executor.setThreadNamePrefix("ext-ai-ingest-");
        executor.setTaskDecorator(AsyncContext::wrap);
        executor.setRejectedExecutionHandler(new ThreadPoolExecutor.AbortPolicy());
        executor.setWaitForTasksToCompleteOnShutdown(true);
        executor.setAwaitTerminationSeconds(10);
        executor.initialize();
        return executor;
    }

    @Bean
    @ConditionalOnMissingBean
    public AiKbIngestionExecutor aiKbIngestionExecutor(
            @Qualifier("extAiIngestExecutor") ThreadPoolTaskExecutor ingestExecutor,
            ExtAiKbMapper kbMapper,
            ExtAiKbDocMapper docMapper,
            ExtAiKbChunkMapper chunkMapper,
            ExtAiModelMapper modelMapper,
            AiKbDocumentParserAndSplitter parserAndSplitter,
            AiKbDocSecurityGuard securityGuard,
            DbBoundedVectorIndexCache dbIndexCache,
            MilvusKbVectorStoreAdapter milvusAdapter,
            ExtAiCacheCoordinator cacheCoordinator,
            SolidExtAiProperties properties,
            ObjectMapper objectMapper,
            ObjectProvider<StorageOperations> storageOperationsProvider,
            ObjectProvider<EmbeddingModelRegistry> embeddingRegistryProvider,
            ObjectProvider<AiAuditService> auditServiceProvider
    ) {
        return new AiKbIngestionExecutor(
                ingestExecutor,
                kbMapper,
                docMapper,
                chunkMapper,
                modelMapper,
                parserAndSplitter,
                securityGuard,
                dbIndexCache,
                milvusAdapter,
                cacheCoordinator,
                properties,
                objectMapper,
                storageOperationsProvider,
                embeddingRegistryProvider,
                auditServiceProvider
        );
    }

    @Bean
    @ConditionalOnMissingBean
    public AiRagRetrievalService aiRagRetrievalService(
            ExtAiKbMapper kbMapper,
            ExtAiModelMapper modelMapper,
            DbBoundedVectorIndexCache dbIndexCache,
            MilvusKbVectorStoreAdapter milvusAdapter,
            ObjectProvider<EmbeddingModelRegistry> embeddingRegistryProvider,
            AiVisibilityEvaluator visibilityEvaluator,
            AiEndpointSsrfGuard ssrfGuard,
            ObjectMapper objectMapper
    ) {
        return new AiRagRetrievalService(
                kbMapper,
                modelMapper,
                dbIndexCache,
                milvusAdapter,
                null,
                visibilityEvaluator,
                ssrfGuard,
                objectMapper,
                embeddingRegistryProvider
        );
    }

    @Bean
    @ConditionalOnMissingBean
    public AiKbUploadService aiKbUploadService(
            SolidExtAiProperties properties,
            AiKbDocSecurityGuard securityGuard,
            ObjectProvider<AiUploadSessionStore> sessionStoreProvider,
            ObjectProvider<StorageOperations> storageOperationsProvider,
            ObjectProvider<StorageProperties> storagePropertiesProvider
    ) {
        AiUploadSessionStore store = sessionStoreProvider.getIfAvailable(InMemoryAiUploadSessionStore::new);
        return new AiKbUploadService(
                properties, securityGuard, store, storageOperationsProvider, storagePropertiesProvider
        );
    }

    @Bean
    @ConditionalOnMissingBean
    public AiKbService aiKbService(
            ExtAiKbMapper kbMapper,
            ExtAiKbDocMapper docMapper,
            ExtAiModelMapper modelMapper,
            AiVisibilityEvaluator visibilityEvaluator,
            DbBoundedVectorIndexCache dbIndexCache,
            AiKbIngestionExecutor ingestionExecutor,
            AiRagRetrievalService ragRetrievalService,
            SolidExtAiProperties properties,
            ObjectMapper objectMapper
    ) {
        return new AiKbService(
                kbMapper,
                docMapper,
                modelMapper,
                visibilityEvaluator,
                dbIndexCache,
                ingestionExecutor,
                ragRetrievalService,
                properties,
                objectMapper
        );
    }

    @Bean
    @ConditionalOnMissingBean
    public AiKbDocService aiKbDocService(
            AiKbService kbService,
            AiKbUploadService uploadService,
            ExtAiKbDocMapper docMapper,
            ExtAiKbChunkMapper chunkMapper,
            AiKbIngestionExecutor ingestionExecutor,
            MilvusKbVectorStoreAdapter milvusAdapter,
            ExtAiCacheCoordinator cacheCoordinator
    ) {
        return new AiKbDocService(
                kbService,
                uploadService,
                docMapper,
                chunkMapper,
                ingestionExecutor,
                milvusAdapter,
                cacheCoordinator
        );
    }

    @Bean
    @ConditionalOnMissingBean
    public AiAuditService aiAuditService(
            ExtAiAuditLogMapper auditLogMapper,
            SolidExtAiProperties properties
    ) {
        return new AiAuditService(auditLogMapper, properties);
    }

    @Bean
    @ConditionalOnMissingBean(AiAuditLogHandler.class)
    public AiAuditLogHandler extAiAuditLogHandler(AiAuditService auditService) {
        return new ExtAiAuditLogHandler(auditService);
    }

    @Bean
    @ConditionalOnMissingBean(AiQuotaPolicyResolver.class)
    public ExtAiQuotaPolicyResolver extAiQuotaPolicyResolver(
            ExtAiQuotaPolicyMapper quotaPolicyMapper,
            SolidExtAiProperties properties
    ) {
        return new ExtAiQuotaPolicyResolver(quotaPolicyMapper, properties);
    }

    @Bean
    @ConditionalOnMissingBean(name = "extAiUsageSettlementListener")
    public AiUsageSettlementListener extAiUsageSettlementListener() {
        return new ExtAiUsageSettlementListener();
    }

    @Bean
    @ConditionalOnMissingBean(AiQuotaChecker.class)
    public AiQuotaChecker extAiQuotaChecker(
            ObjectProvider<StringRedisTemplate> redisTemplateProvider,
            ObjectProvider<AtengAiProperties> bootAiPropertiesProvider,
            ExtAiQuotaPolicyResolver policyResolver,
            ObjectProvider<AiUsageSettlementListener> settlementListenersProvider
    ) {
        AtengAiQuotaProperties effectiveProps = new AtengAiQuotaProperties();
        AtengAiProperties bootProps = bootAiPropertiesProvider.getIfAvailable();
        if (bootProps != null && bootProps.getQuota() != null) {
            effectiveProps.setKeyPrefix(bootProps.getQuota().getKeyPrefix());
        }
        effectiveProps.setEnabled(true);
        effectiveProps.setIsolateByModel(true);

        List<AiUsageSettlementListener> listeners = settlementListenersProvider.orderedStream().toList();
        StringRedisTemplate redisTemplate = redisTemplateProvider.getIfAvailable();
        if (redisTemplate != null) {
            return new ExtAiRedisQuotaChecker(
                    effectiveProps, redisTemplate, Clock.systemDefaultZone(), policyResolver, listeners, null
            );
        }
        return new ExtAiInMemoryQuotaChecker(
                effectiveProps, Clock.systemDefaultZone(), policyResolver, listeners, null
        );
    }

    @Bean
    @ConditionalOnMissingBean
    public AiQuotaEnforcementService aiQuotaEnforcementService(
            ExtAiQuotaPolicyMapper quotaPolicyMapper,
            ExtAiModelMapper modelMapper,
            ExtAiQuotaPolicyResolver policyResolver,
            AiQuotaChecker quotaChecker,
            ObjectProvider<AiRateLimiter> rateLimiterProvider,
            ExtAiCacheCoordinator cacheCoordinator
    ) {
        return new AiQuotaEnforcementService(
                quotaPolicyMapper, modelMapper, policyResolver, quotaChecker, rateLimiterProvider, cacheCoordinator
        );
    }

    @Bean("extAiStreamExecutor")
    @ConditionalOnMissingBean(name = "extAiStreamExecutor")
    public ThreadPoolTaskExecutor extAiStreamExecutor() {
        ThreadPoolTaskExecutor executor = new ThreadPoolTaskExecutor();
        executor.setCorePoolSize(4);
        executor.setMaxPoolSize(16);
        executor.setQueueCapacity(256);
        executor.setThreadNamePrefix("ext-ai-stream-");
        executor.setTaskDecorator(AsyncContext::wrap);
        executor.setRejectedExecutionHandler(new ThreadPoolExecutor.AbortPolicy());
        executor.setWaitForTasksToCompleteOnShutdown(true);
        executor.setAwaitTerminationSeconds(10);
        executor.initialize();
        return executor;
    }

    @Bean
    @ConditionalOnMissingBean(AiStreamOwnershipStore.class)
    public AiStreamOwnershipStore aiStreamOwnershipStore(
            ObjectProvider<StringRedisTemplate> redisTemplateProvider,
            ObjectMapper objectMapper
    ) {
        StringRedisTemplate redisTemplate = redisTemplateProvider.getIfAvailable();
        if (redisTemplate != null) {
            return new RedisAiStreamOwnershipStore(redisTemplate, objectMapper);
        }
        return new InMemoryAiStreamOwnershipStore();
    }

    @Bean
    @ConditionalOnMissingBean
    public AiStreamCancelCoordinator aiStreamCancelCoordinator(
            ObjectProvider<ActiveStreamRegistry> activeStreamRegistryProvider,
            ObjectProvider<StringRedisTemplate> redisTemplateProvider
    ) {
        return new AiStreamCancelCoordinator(activeStreamRegistryProvider, redisTemplateProvider);
    }

    @Bean
    @ConditionalOnMissingBean
    public AiAssistantService aiAssistantService(
            ExtAiAssistantMapper assistantMapper,
            ExtAiModelMapper modelMapper,
            ExtAiPromptMapper promptMapper,
            ExtAiKbMapper kbMapper,
            AiVisibilityEvaluator visibilityEvaluator,
            SolidExtAiProperties properties,
            ObjectMapper objectMapper
    ) {
        return new AiAssistantService(
                assistantMapper, modelMapper, promptMapper, kbMapper, visibilityEvaluator, properties, objectMapper
        );
    }

    @Bean
    @ConditionalOnMissingBean
    public AiSessionService aiSessionService(
            ExtAiSessionMapper sessionMapper,
            ExtAiMessageMapper messageMapper,
            ExtAiAssistantMapper assistantMapper,
            ExtAiModelMapper modelMapper,
            AiAssistantService assistantService,
            AiVisibilityEvaluator visibilityEvaluator,
            ObjectMapper objectMapper
    ) {
        return new AiSessionService(
                sessionMapper, messageMapper, assistantMapper, modelMapper,
                assistantService, visibilityEvaluator, objectMapper
        );
    }

    @Bean
    @ConditionalOnMissingBean
    public AiConversationHelper aiConversationHelper(
            ExtAiModelMapper modelMapper,
            ExtAiPromptMapper promptMapper,
            AiEndpointSsrfGuard ssrfGuard,
            ObjectProvider<PromptRegistry> promptRegistryProvider,
            ObjectProvider<AiGuardrail> guardrailProvider,
            SolidExtAiProperties properties,
            ObjectMapper objectMapper
    ) {
        return new AiConversationHelper(
                modelMapper, promptMapper, ssrfGuard, promptRegistryProvider, guardrailProvider, properties, objectMapper
        );
    }

    @Bean
    @ConditionalOnMissingBean
    public AiChatStreamService aiChatStreamService(
            ExtAiSessionMapper sessionMapper,
            ExtAiMessageMapper messageMapper,
            AiAssistantService assistantService,
            AiSessionService sessionService,
            AiConversationHelper conversationHelper,
            AiRagRetrievalService ragRetrievalService,
            AiQuotaEnforcementService quotaEnforcementService,
            AiAuditService auditService,
            AiStreamOwnershipStore streamOwnershipStore,
            AiStreamCancelCoordinator streamCancelCoordinator,
            ObjectProvider<AiModelRegistry> modelRegistryProvider,
            ObjectProvider<ActiveStreamRegistry> activeStreamRegistryProvider,
            ObjectProvider<AtengAiStreamingProperties> streamingPropertiesProvider,
            @Qualifier("extAiStreamExecutor") ThreadPoolTaskExecutor streamExecutor,
            SolidExtAiProperties properties,
            ObjectMapper objectMapper
    ) {
        return new AiChatStreamService(
                sessionMapper,
                messageMapper,
                assistantService,
                sessionService,
                conversationHelper,
                ragRetrievalService,
                quotaEnforcementService,
                auditService,
                streamOwnershipStore,
                streamCancelCoordinator,
                modelRegistryProvider,
                activeStreamRegistryProvider,
                streamingPropertiesProvider,
                streamExecutor,
                properties,
                objectMapper
        );
    }

    @Bean
    @ConditionalOnMissingBean(SolidAiService.class)
    public SolidAiService solidAiService(
            ExtAiAssistantMapper assistantMapper,
            ExtAiKbMapper kbMapper,
            ExtAiModelMapper modelMapper,
            AiAssistantService assistantService,
            AiConversationHelper conversationHelper,
            AiRagRetrievalService ragRetrievalService,
            AiQuotaEnforcementService quotaEnforcementService,
            AiAuditService auditService,
            AiVisibilityEvaluator visibilityEvaluator,
            ObjectProvider<AiModelRegistry> modelRegistryProvider,
            SolidExtAiProperties properties,
            ObjectMapper objectMapper
    ) {
        return new SolidAiServiceImpl(
                assistantMapper,
                kbMapper,
                modelMapper,
                assistantService,
                conversationHelper,
                ragRetrievalService,
                quotaEnforcementService,
                auditService,
                visibilityEvaluator,
                modelRegistryProvider,
                properties,
                objectMapper
        );
    }

    @Bean
    @ConditionalOnMissingBean
    public ExtAiUserDeletedListener extAiUserDeletedListener(
            ExtAiSessionMapper sessionMapper,
            ExtAiAssistantMapper assistantMapper,
            ExtAiKbMapper kbMapper,
            ExtAiKbDocMapper kbDocMapper,
            AiKbIngestionExecutor ingestionExecutor
    ) {
        return new ExtAiUserDeletedListener(sessionMapper, assistantMapper, kbMapper, kbDocMapper, ingestionExecutor);
    }

    /**
     * 可选 Redis 分布式知识库上传会话存储配置。
     */
    @Configuration(proxyBeanMethods = false)
    @ConditionalOnClass(name = "org.springframework.data.redis.core.StringRedisTemplate")
    @ConditionalOnBean(type = "org.springframework.data.redis.core.StringRedisTemplate")
    @ConditionalOnProperty(prefix = "ateng.solid.ext.ai", name = "enabled", havingValue = "true")
    static class RedisAiUploadSupportConfiguration {

        @Bean
        @ConditionalOnMissingBean(AiUploadSessionStore.class)
        public AiUploadSessionStore redisAiUploadSessionStore(
                StringRedisTemplate stringRedisTemplate,
                ObjectMapper objectMapper
        ) {
            return new RedisAiUploadSessionStore(stringRedisTemplate, objectMapper);
        }
    }

    /**
     * 知识库摄取 5 分钟分布式租约超时孤儿文档巡检与每日 04:00 审计/临时暂存清理定时任务配置。
     */
    @Configuration(proxyBeanMethods = false)
    @EnableScheduling
    @ConditionalOnProperty(prefix = "ateng.solid.ext.ai", name = "enabled", havingValue = "true")
    static class AiKbLeaseOrphanSchedulingConfiguration {

        @Bean
        @ConditionalOnMissingBean
        public AiKbLeaseOrphanScheduler aiKbLeaseOrphanScheduler(
                ExtAiKbDocMapper docMapper,
                SolidExtAiProperties properties
        ) {
            return new AiKbLeaseOrphanScheduler(docMapper, properties);
        }

        @Bean
        @ConditionalOnMissingBean
        public AiAuditAndTmpCleanupScheduler aiAuditAndTmpCleanupScheduler(
                ExtAiAuditLogMapper auditLogMapper,
                SolidExtAiProperties properties,
                ObjectProvider<StringRedisTemplate> redisTemplateProvider,
                ObjectProvider<StorageOperations> storageOperationsProvider
        ) {
            return new AiAuditAndTmpCleanupScheduler(
                    auditLogMapper, properties, redisTemplateProvider, storageOperationsProvider
            );
        }
    }

    /**
     * 可选 Redis Pub/Sub 跨实例模型/提示词/配额热驱逐与 SSE 流式生成跨节点取消订阅装配。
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

        @Bean
        @ConditionalOnMissingBean
        public ExtAiStreamCancelRegistrar extAiStreamCancelRegistrar(
                ObjectProvider<RedisMessageListenerContainer> containerProvider,
                AiStreamCancelCoordinator streamCancelCoordinator
        ) {
            return new ExtAiStreamCancelRegistrar(containerProvider, streamCancelCoordinator);
        }
    }
}
