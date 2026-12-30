package io.github.atengk.solid.ext.document.autoconfigure;

import com.fasterxml.jackson.databind.ObjectMapper;
import io.github.atengk.boot.document.font.DocumentFontResolver;
import io.github.atengk.boot.document.pdf.PdfTemplate;
import io.github.atengk.boot.document.spi.DocumentConverter;
import io.github.atengk.boot.document.word.WordTemplate;
import io.github.atengk.boot.flyway.spi.FlywayModuleRegistration;
import io.github.atengk.boot.storage.properties.StorageProperties;
import io.github.atengk.boot.storage.template.StorageOperations;
import io.github.atengk.solid.common.properties.SolidTenantProperties;
import io.github.atengk.solid.common.spi.document.SolidDocumentService;
import io.github.atengk.solid.common.spi.extension.ExtensionFlywayConventions;
import io.github.atengk.solid.common.spi.extension.SolidExtensionDescriptor;
import io.github.atengk.solid.common.spi.task.SolidAsyncTaskSubmitter;
import io.github.atengk.solid.ext.document.controller.DocCapabilityController;
import io.github.atengk.solid.ext.document.controller.DocGovernController;
import io.github.atengk.solid.ext.document.controller.DocRecordController;
import io.github.atengk.solid.ext.document.controller.DocSealController;
import io.github.atengk.solid.ext.document.controller.DocTemplateController;
import io.github.atengk.solid.ext.document.controller.DocumentWebOperatorResolver;
import io.github.atengk.solid.ext.document.engine.DocBatchRenderAsyncTaskHandler;
import io.github.atengk.solid.ext.document.engine.DocTemplateRenderEngine;
import io.github.atengk.solid.ext.document.engine.PdfGovernancePipelineEngine;
import io.github.atengk.solid.ext.document.guard.ExtDocumentProdFailFastGuard;
import io.github.atengk.solid.ext.document.listener.ExtDocumentUserDeletedListener;
import io.github.atengk.solid.ext.document.mapper.ExtDocRecordMapper;
import io.github.atengk.solid.ext.document.mapper.ExtDocSealMapper;
import io.github.atengk.solid.ext.document.mapper.ExtDocTemplateMapper;
import io.github.atengk.solid.ext.document.properties.SolidExtDocumentProperties;
import io.github.atengk.solid.ext.document.scheduler.DocCleanupLock;
import io.github.atengk.solid.ext.document.scheduler.DocumentCleanupScheduler;
import io.github.atengk.solid.ext.document.scheduler.RedisDocCleanupLock;
import io.github.atengk.solid.ext.document.search.ExtDocumentGlobalSearchProvider;
import io.github.atengk.solid.ext.document.service.DocCapabilityService;
import io.github.atengk.solid.ext.document.service.DocGovernService;
import io.github.atengk.solid.ext.document.service.DocGovernUploadService;
import io.github.atengk.solid.ext.document.service.DocRecordService;
import io.github.atengk.solid.ext.document.service.DocSealService;
import io.github.atengk.solid.ext.document.service.DocTemplateRenderService;
import io.github.atengk.solid.ext.document.service.DocTemplateService;
import io.github.atengk.solid.ext.document.service.SolidDocumentServiceImpl;
import io.github.atengk.solid.ext.document.session.DocUploadSessionStore;
import io.github.atengk.solid.ext.document.session.InMemoryDocUploadSessionStore;
import io.github.atengk.solid.ext.document.session.RedisDocUploadSessionStore;
import io.github.atengk.solid.ext.document.support.DocumentFieldSchemaSupport;
import io.github.atengk.solid.ext.document.support.DocumentPrintPresetSupport;
import io.github.atengk.solid.ext.document.support.DocumentSecurityGuard;
import io.github.atengk.solid.system.api.service.RemoteExtensionService;
import io.github.atengk.solid.system.api.service.RemotePermissionService;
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
import org.springframework.scheduling.annotation.EnableScheduling;

import java.time.Clock;

/**
 * {@code ext-document} 文档模板套打、双域视觉印章与 PDF 安全治理扩展自动装配入口。
 * <p>
 * 仅在 {@code ateng.solid.ext.document.enabled=true} 时激活，注册双库 Flyway {@code ext_document}（顺位 {@code 230}）、
 * 扩展元数据描述符（{@code id = "document"}）、生产三项 Fail-Fast 守卫，以及能力探测、模板与印章服务闭环。
 * </p>
 *
 * @author Ateng
 * @since 2026-12-17
 */
@AutoConfiguration(
        beforeName = "io.github.atengk.solid.common.autoconfigure.DocumentCommonAutoConfiguration",
        afterName = {
                "com.baomidou.mybatisplus.autoconfigure.MybatisPlusAutoConfiguration",
                "io.github.atengk.boot.document.autoconfigure.AtengDocumentAutoConfiguration"
        }
)
@ConditionalOnProperty(prefix = "ateng.solid.ext.document", name = "enabled", havingValue = "true")
@EnableConfigurationProperties(SolidExtDocumentProperties.class)
@MapperScan("io.github.atengk.solid.ext.document.mapper")
@Import({
        DocCapabilityController.class,
        DocTemplateController.class,
        DocSealController.class,
        DocGovernController.class,
        DocRecordController.class
})
public class ExtDocumentAutoConfiguration {

    /**
     * 扩展唯一标识
     */
    public static final String EXTENSION_ID = "document";

    /**
     * 文档中心独立 Flyway 迁移顺位（230）
     */
    public static final int DOCUMENT_FLYWAY_ORDER = ExtensionFlywayConventions.DEFAULT_MODULE_ORDER + 130;

    /**
     * 注册文档中心双库独立 Flyway 迁移模块。
     *
     * @return {@link FlywayModuleRegistration}
     */
    @Bean
    @ConditionalOnClass(FlywayModuleRegistration.class)
    public FlywayModuleRegistration extDocumentFlywayRegistration() {
        return FlywayModuleRegistration.builder(ExtensionFlywayConventions.moduleName(EXTENSION_ID))
                .locations(ExtensionFlywayConventions.migrationLocation(EXTENSION_ID))
                .table(ExtensionFlywayConventions.historyTableName(EXTENSION_ID))
                .baselineOnMigrate(true)
                .baselineVersion(ExtensionFlywayConventions.DEFAULT_BASELINE_VERSION)
                .order(DOCUMENT_FLYWAY_ORDER)
                .build();
    }

    /**
     * 注册文档中心扩展描述符（登录前零暴露、双形态前端可见并受租户套餐门控）。
     *
     * @return {@link SolidExtensionDescriptor}
     */
    @Bean
    @ConditionalOnMissingBean(name = "extDocumentDescriptor")
    public SolidExtensionDescriptor extDocumentDescriptor() {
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
    public ExtDocumentProdFailFastGuard extDocumentProdFailFastGuard(
            SolidExtDocumentProperties properties,
            Environment environment,
            ListableBeanFactory beanFactory,
            ObjectProvider<DocumentFontResolver> fontResolverProvider
    ) {
        return new ExtDocumentProdFailFastGuard(properties, environment, beanFactory, fontResolverProvider);
    }

    @Bean
    @ConditionalOnMissingBean
    public DocumentSecurityGuard documentSecurityGuard(
            SolidExtDocumentProperties properties,
            ObjectProvider<PdfTemplate> pdfTemplateProvider
    ) {
        return new DocumentSecurityGuard(properties, pdfTemplateProvider);
    }

    @Bean
    @ConditionalOnMissingBean
    public DocumentFieldSchemaSupport documentFieldSchemaSupport(
            ObjectMapper objectMapper,
            ObjectProvider<WordTemplate> wordTemplateProvider,
            ObjectProvider<PdfTemplate> pdfTemplateProvider
    ) {
        return new DocumentFieldSchemaSupport(objectMapper, wordTemplateProvider, pdfTemplateProvider);
    }

    @Bean
    @ConditionalOnMissingBean
    public DocumentPrintPresetSupport documentPrintPresetSupport(ObjectMapper objectMapper) {
        return new DocumentPrintPresetSupport(objectMapper);
    }

    @Bean
    @ConditionalOnMissingBean
    public DocumentWebOperatorResolver documentWebOperatorResolver(
            ObjectProvider<SolidTenantProperties> tenantPropertiesProvider,
            ObjectProvider<RemoteExtensionService> remoteExtensionServiceProvider
    ) {
        return new DocumentWebOperatorResolver(tenantPropertiesProvider, remoteExtensionServiceProvider);
    }

    @Bean
    @ConditionalOnMissingBean
    public DocCapabilityService docCapabilityService(
            SolidExtDocumentProperties properties,
            ObjectProvider<DocumentConverter> documentConverterProvider,
            ObjectProvider<SolidAsyncTaskSubmitter> asyncTaskSubmitterProvider
    ) {
        return new DocCapabilityService(properties, documentConverterProvider, asyncTaskSubmitterProvider);
    }

    @Bean
    @ConditionalOnMissingBean
    public DocTemplateService docTemplateService(
            ExtDocTemplateMapper templateMapper,
            DocumentSecurityGuard securityGuard,
            DocumentFieldSchemaSupport fieldSchemaSupport,
            DocumentPrintPresetSupport printPresetSupport,
            ObjectProvider<StorageOperations> storageOperationsProvider
    ) {
        return new DocTemplateService(
                templateMapper, securityGuard, fieldSchemaSupport, printPresetSupport, storageOperationsProvider
        );
    }

    @Bean
    @ConditionalOnMissingBean
    public DocSealService docSealService(
            ExtDocSealMapper sealMapper,
            DocumentSecurityGuard securityGuard,
            ObjectProvider<StorageOperations> storageOperationsProvider,
            ObjectProvider<RemotePermissionService> remotePermissionServiceProvider
    ) {
        return new DocSealService(sealMapper, securityGuard, storageOperationsProvider, remotePermissionServiceProvider);
    }

    @Bean
    @ConditionalOnMissingBean
    public ExtDocumentUserDeletedListener extDocumentUserDeletedListener(DocSealService docSealService) {
        return new ExtDocumentUserDeletedListener(docSealService);
    }

    @Bean
    @ConditionalOnMissingBean
    public PdfGovernancePipelineEngine pdfGovernancePipelineEngine(
            SolidExtDocumentProperties properties,
            DocumentSecurityGuard securityGuard,
            ObjectProvider<PdfTemplate> pdfTemplateProvider,
            DocSealService docSealService
    ) {
        return new PdfGovernancePipelineEngine(properties, securityGuard, pdfTemplateProvider, docSealService);
    }

    @Bean
    @ConditionalOnMissingBean
    public DocTemplateRenderEngine docTemplateRenderEngine(
            SolidExtDocumentProperties properties,
            DocumentFieldSchemaSupport fieldSchemaSupport,
            DocSealService docSealService,
            ObjectProvider<PdfTemplate> pdfTemplateProvider,
            ObjectProvider<DocumentConverter> documentConverterProvider
    ) {
        return new DocTemplateRenderEngine(
                properties, fieldSchemaSupport, docSealService, pdfTemplateProvider, documentConverterProvider
        );
    }

    @Bean
    @ConditionalOnMissingBean
    public DocGovernUploadService docGovernUploadService(
            SolidExtDocumentProperties properties,
            DocumentSecurityGuard securityGuard,
            ObjectProvider<DocUploadSessionStore> sessionStoreProvider,
            ObjectProvider<StorageOperations> storageOperationsProvider,
            ObjectProvider<StorageProperties> storagePropertiesProvider
    ) {
        DocUploadSessionStore store = sessionStoreProvider.getIfAvailable(InMemoryDocUploadSessionStore::new);
        return new DocGovernUploadService(
                properties, securityGuard, store, storageOperationsProvider, storagePropertiesProvider
        );
    }

    @Bean
    @ConditionalOnMissingBean
    public DocRecordService docRecordService(
            ExtDocRecordMapper recordMapper,
            ExtDocTemplateMapper templateMapper,
            SolidExtDocumentProperties properties,
            PdfGovernancePipelineEngine governanceEngine,
            DocumentPrintPresetSupport printPresetSupport,
            ObjectMapper objectMapper,
            ObjectProvider<StorageOperations> storageOperationsProvider,
            ObjectProvider<RemotePermissionService> remotePermissionServiceProvider,
            ObjectProvider<Clock> clockProvider
    ) {
        return new DocRecordService(
                recordMapper,
                templateMapper,
                properties,
                governanceEngine,
                printPresetSupport,
                objectMapper,
                storageOperationsProvider,
                remotePermissionServiceProvider,
                clockProvider.getIfAvailable(Clock::systemDefaultZone)
        );
    }

    @Bean
    @ConditionalOnMissingBean
    public ExtDocumentGlobalSearchProvider extDocumentGlobalSearchProvider(
            ExtDocRecordMapper recordMapper,
            ExtDocTemplateMapper templateMapper,
            ObjectProvider<SolidTenantProperties> tenantPropertiesProvider,
            ObjectProvider<RemoteExtensionService> remoteExtensionServiceProvider
    ) {
        return new ExtDocumentGlobalSearchProvider(
                recordMapper, templateMapper, tenantPropertiesProvider, remoteExtensionServiceProvider
        );
    }

    @Bean
    @ConditionalOnMissingBean
    public DocTemplateRenderService docTemplateRenderService(
            SolidExtDocumentProperties properties,
            DocTemplateService templateService,
            DocumentFieldSchemaSupport fieldSchemaSupport,
            DocTemplateRenderEngine renderEngine,
            PdfGovernancePipelineEngine governanceEngine,
            DocRecordService recordService,
            ObjectMapper objectMapper,
            ObjectProvider<SolidAsyncTaskSubmitter> asyncTaskSubmitterProvider
    ) {
        return new DocTemplateRenderService(
                properties,
                templateService,
                fieldSchemaSupport,
                renderEngine,
                governanceEngine,
                recordService,
                objectMapper,
                asyncTaskSubmitterProvider
        );
    }

    @Bean
    @ConditionalOnMissingBean
    public DocGovernService docGovernService(
            DocGovernUploadService uploadService,
            DocRecordService recordService,
            PdfGovernancePipelineEngine governanceEngine
    ) {
        return new DocGovernService(uploadService, recordService, governanceEngine);
    }

    @Bean
    @ConditionalOnMissingBean
    public DocBatchRenderAsyncTaskHandler docBatchRenderAsyncTaskHandler(
            SolidExtDocumentProperties properties,
            DocTemplateRenderService renderService,
            ObjectMapper objectMapper
    ) {
        return new DocBatchRenderAsyncTaskHandler(properties, renderService, objectMapper);
    }

    @Bean
    @ConditionalOnMissingBean(SolidDocumentService.class)
    public SolidDocumentService solidDocumentService(
            DocTemplateService templateService,
            DocTemplateRenderService templateRenderService,
            DocTemplateRenderEngine renderEngine,
            PdfGovernancePipelineEngine governanceEngine,
            DocRecordService recordService
    ) {
        return new SolidDocumentServiceImpl(
                templateService, templateRenderService, renderEngine, governanceEngine, recordService
        );
    }

    /**
     * 可选 Redis 分布式大 PDF 上传会话与清理互斥锁配置（仅当容器存在 {@code StringRedisTemplate} 时激活）。
     */
    @Configuration(proxyBeanMethods = false)
    @ConditionalOnClass(name = "org.springframework.data.redis.core.StringRedisTemplate")
    @ConditionalOnBean(type = "org.springframework.data.redis.core.StringRedisTemplate")
    @ConditionalOnProperty(prefix = "ateng.solid.ext.document", name = "enabled", havingValue = "true")
    static class RedisDocumentSupportConfiguration {

        @Bean
        @ConditionalOnMissingBean(DocUploadSessionStore.class)
        public DocUploadSessionStore redisDocUploadSessionStore(
                StringRedisTemplate stringRedisTemplate,
                ObjectMapper objectMapper
        ) {
            return new RedisDocUploadSessionStore(stringRedisTemplate, objectMapper);
        }

        @Bean
        @ConditionalOnMissingBean(DocCleanupLock.class)
        public DocCleanupLock redisDocCleanupLock(StringRedisTemplate stringRedisTemplate) {
            return new RedisDocCleanupLock(stringRedisTemplate);
        }
    }

    /**
     * 文档中心每日低峰（默认 {@code 03:55}）正交清理定时任务配置。
     */
    @Configuration(proxyBeanMethods = false)
    @EnableScheduling
    @ConditionalOnProperty(prefix = "ateng.solid.ext.document", name = "enabled", havingValue = "true")
    static class DocumentCleanupSchedulingConfiguration {

        @Bean
        @ConditionalOnMissingBean
        public DocumentCleanupScheduler documentCleanupScheduler(
                ExtDocRecordMapper recordMapper,
                SolidExtDocumentProperties properties,
                ObjectProvider<StorageOperations> storageOperationsProvider,
                ObjectProvider<DocCleanupLock> cleanupLockProvider,
                ObjectProvider<Clock> clockProvider
        ) {
            return new DocumentCleanupScheduler(
                    recordMapper,
                    properties,
                    storageOperationsProvider,
                    cleanupLockProvider,
                    clockProvider.getIfAvailable(Clock::systemDefaultZone)
            );
        }
    }
}
