package io.github.atengk.solid.ext.i18n.autoconfigure;

import io.github.atengk.boot.core.spi.TenantIgnoreTableProvider;
import io.github.atengk.boot.flyway.spi.FlywayModuleRegistration;
import io.github.atengk.boot.i18n.autoconfigure.AtengI18nAutoConfiguration;
import io.github.atengk.boot.i18n.broadcaster.I18nInvalidationBroadcaster;
import io.github.atengk.boot.i18n.cache.I18nL2CacheStore;
import io.github.atengk.boot.i18n.core.DynamicMessageSource;
import io.github.atengk.boot.i18n.spi.I18nMessageLoader;
import io.github.atengk.solid.common.properties.SolidTenantProperties;
import io.github.atengk.solid.common.spi.extension.ExtensionFlywayConventions;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.github.atengk.solid.ext.i18n.codec.I18nJsonCodec;
import io.github.atengk.solid.ext.i18n.controller.I18nCacheController;
import io.github.atengk.solid.ext.i18n.controller.I18nLanguageController;
import io.github.atengk.solid.ext.i18n.controller.I18nMessageController;
import io.github.atengk.solid.ext.i18n.controller.I18nMessageTransferController;
import io.github.atengk.solid.ext.i18n.controller.I18nPublicController;
import io.github.atengk.solid.ext.i18n.controller.I18nWebOperatorResolver;
import io.github.atengk.solid.ext.i18n.loader.DbI18nMessageLoader;
import io.github.atengk.solid.ext.i18n.loader.ExtI18nWarmupRunner;
import io.github.atengk.solid.ext.i18n.mapper.ExtI18nLanguageMapper;
import io.github.atengk.solid.ext.i18n.mapper.ExtI18nMessageMapper;
import io.github.atengk.solid.ext.i18n.runtime.autoconfigure.ExtI18nRuntimePreAutoConfiguration;
import io.github.atengk.solid.ext.i18n.runtime.descriptor.SolidI18nExtensionDescriptor;
import io.github.atengk.solid.ext.i18n.runtime.properties.SolidExtI18nProperties;
import io.github.atengk.solid.ext.i18n.service.I18nCacheRefreshService;
import io.github.atengk.solid.ext.i18n.service.I18nLanguageService;
import io.github.atengk.solid.ext.i18n.service.I18nMessageBatchPersistHelper;
import io.github.atengk.solid.ext.i18n.service.I18nMessageService;
import io.github.atengk.solid.ext.i18n.service.I18nMessageTransferService;
import io.github.atengk.solid.ext.i18n.service.I18nPublicService;
import io.github.atengk.solid.ext.i18n.support.I18nCacheSyncSupport;
import io.github.atengk.solid.ext.i18n.support.I18nImportFeedbackStore;
import io.github.atengk.solid.system.api.service.RemoteTenantService;
import org.springframework.core.env.Environment;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.mybatis.spring.annotation.MapperScan;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnClass;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;

import java.util.Set;

/**
 * {@code ext-i18n} 企业动态多语言国际化治理主扩展自动装配入口。
 *
 * <p>仅在 {@code ateng.solid.ext.i18n.enabled=true} 时激活，注册双库 Flyway {@code ext_i18n}（顺位 {@code 240}）、
 * 平台全局语种表多租户忽略规则、权威数据库 {@link I18nMessageLoader}、启动预热器以及语种/词条治理/导入导出/公开/刷新缓存端点。</p>
 *
 * @author Ateng
 * @since 2026-12-17
 */
@AutoConfiguration(
        afterName = "com.baomidou.mybatisplus.autoconfigure.MybatisPlusAutoConfiguration",
        before = {
                ExtI18nRuntimePreAutoConfiguration.class,
                AtengI18nAutoConfiguration.class
        }
)
@ConditionalOnProperty(prefix = "ateng.solid.ext.i18n", name = "enabled", havingValue = "true")
@EnableConfigurationProperties(SolidExtI18nProperties.class)
@MapperScan("io.github.atengk.solid.ext.i18n.mapper")
@Import({
        I18nPublicController.class,
        I18nLanguageController.class,
        I18nCacheController.class,
        I18nMessageController.class,
        I18nMessageTransferController.class
})
public class ExtI18nAutoConfiguration {

    /**
     * 多语言独立 Flyway 迁移顺位（240，紧随文档中心 230 之后）
     */
    public static final int I18N_FLYWAY_ORDER = ExtensionFlywayConventions.DEFAULT_MODULE_ORDER + 140;

    /**
     * 注册多语言双库独立 Flyway 迁移模块（历史表 {@code flyway_schema_history_ext_i18n} 由底座自动忽略租户隔离）。
     *
     * @return {@link FlywayModuleRegistration}
     */
    @Bean
    @ConditionalOnClass(FlywayModuleRegistration.class)
    public FlywayModuleRegistration extI18nFlywayRegistration() {
        return FlywayModuleRegistration.builder(ExtensionFlywayConventions.moduleName(SolidI18nExtensionDescriptor.EXTENSION_ID))
                .locations(ExtensionFlywayConventions.migrationLocation(SolidI18nExtensionDescriptor.EXTENSION_ID))
                .table(ExtensionFlywayConventions.historyTableName(SolidI18nExtensionDescriptor.EXTENSION_ID))
                .baselineOnMigrate(true)
                .baselineVersion(ExtensionFlywayConventions.DEFAULT_BASELINE_VERSION)
                .order(I18N_FLYWAY_ORDER)
                .build();
    }

    /**
     * 将无 {@code tenant_id} 的平台全局语种表 {@code ext_i18n_language} 注册至多租户忽略表清单。
     *
     * @return {@link TenantIgnoreTableProvider} 实例
     */
    @Bean
    public TenantIgnoreTableProvider extI18nTenantIgnoreTableProvider() {
        return () -> Set.of("ext_i18n_language");
    }

    /**
     * 注册权威数据库词条加载器（阻止前置装配退回只读 L2 适配器）。
     *
     * @param languageMapper 语种 Mapper
     * @param messageMapper  词条 Mapper
     * @return {@link DbI18nMessageLoader} 实例
     */
    @Bean
    @ConditionalOnMissingBean(I18nMessageLoader.class)
    public DbI18nMessageLoader dbI18nMessageLoader(
            ExtI18nLanguageMapper languageMapper,
            ExtI18nMessageMapper messageMapper
    ) {
        return new DbI18nMessageLoader(languageMapper, messageMapper);
    }

    @Bean
    @ConditionalOnMissingBean
    public I18nCacheSyncSupport i18nCacheSyncSupport(
            DbI18nMessageLoader dbI18nMessageLoader,
            ObjectProvider<I18nL2CacheStore> l2CacheStoreProvider,
            ObjectProvider<DynamicMessageSource> dynamicMessageSourceProvider,
            ObjectProvider<I18nInvalidationBroadcaster> broadcasterProvider
    ) {
        return new I18nCacheSyncSupport(
                dbI18nMessageLoader,
                l2CacheStoreProvider,
                dynamicMessageSourceProvider,
                broadcasterProvider
        );
    }

    @Bean
    @ConditionalOnMissingBean
    public ExtI18nWarmupRunner extI18nWarmupRunner(
            SolidExtI18nProperties properties,
            ExtI18nLanguageMapper languageMapper,
            ExtI18nMessageMapper messageMapper,
            I18nCacheSyncSupport cacheSyncSupport
    ) {
        return new ExtI18nWarmupRunner(properties, languageMapper, messageMapper, cacheSyncSupport);
    }

    @Bean
    @ConditionalOnMissingBean
    public I18nWebOperatorResolver i18nWebOperatorResolver(
            ObjectProvider<SolidTenantProperties> tenantPropertiesProvider
    ) {
        return new I18nWebOperatorResolver(tenantPropertiesProvider);
    }

    @Bean
    @ConditionalOnMissingBean
    public I18nLanguageService i18nLanguageService(
            ExtI18nLanguageMapper languageMapper,
            ExtI18nMessageMapper messageMapper,
            I18nCacheSyncSupport cacheSyncSupport
    ) {
        return new I18nLanguageService(languageMapper, messageMapper, cacheSyncSupport);
    }

    @Bean
    @ConditionalOnMissingBean
    public I18nPublicService i18nPublicService(
            ExtI18nLanguageMapper languageMapper,
            ExtI18nMessageMapper messageMapper,
            SolidExtI18nProperties properties,
            ObjectProvider<RemoteTenantService> remoteTenantServiceProvider
    ) {
        return new I18nPublicService(languageMapper, messageMapper, properties, remoteTenantServiceProvider);
    }

    @Bean
    @ConditionalOnMissingBean
    public I18nCacheRefreshService i18nCacheRefreshService(
            ExtI18nLanguageMapper languageMapper,
            ExtI18nMessageMapper messageMapper,
            I18nCacheSyncSupport cacheSyncSupport
    ) {
        return new I18nCacheRefreshService(languageMapper, messageMapper, cacheSyncSupport);
    }

    @Bean
    @ConditionalOnMissingBean
    public I18nJsonCodec i18nJsonCodec(ObjectProvider<ObjectMapper> objectMapperProvider) {
        return new I18nJsonCodec(objectMapperProvider.getIfAvailable(ObjectMapper::new));
    }

    @Bean
    @ConditionalOnMissingBean
    public I18nImportFeedbackStore i18nImportFeedbackStore(
            ObjectProvider<StringRedisTemplate> redisTemplateProvider,
            ObjectProvider<ObjectMapper> objectMapperProvider,
            Environment environment
    ) {
        return new I18nImportFeedbackStore(
                redisTemplateProvider,
                objectMapperProvider.getIfAvailable(ObjectMapper::new),
                environment
        );
    }

    @Bean
    @ConditionalOnMissingBean
    public I18nMessageBatchPersistHelper i18nMessageBatchPersistHelper(
            ExtI18nMessageMapper messageMapper,
            I18nCacheSyncSupport cacheSyncSupport
    ) {
        return new I18nMessageBatchPersistHelper(messageMapper, cacheSyncSupport);
    }

    @Bean
    @ConditionalOnMissingBean
    public I18nMessageService i18nMessageService(
            ExtI18nLanguageMapper languageMapper,
            ExtI18nMessageMapper messageMapper,
            SolidExtI18nProperties properties,
            I18nCacheSyncSupport cacheSyncSupport
    ) {
        return new I18nMessageService(languageMapper, messageMapper, properties, cacheSyncSupport);
    }

    @Bean
    @ConditionalOnMissingBean
    public I18nMessageTransferService i18nMessageTransferService(
            I18nMessageService messageService,
            I18nMessageBatchPersistHelper batchPersistHelper,
            I18nJsonCodec jsonCodec,
            I18nImportFeedbackStore feedbackStore,
            ExtI18nLanguageMapper languageMapper,
            ExtI18nMessageMapper messageMapper,
            SolidExtI18nProperties properties
    ) {
        return new I18nMessageTransferService(
                messageService,
                batchPersistHelper,
                jsonCodec,
                feedbackStore,
                languageMapper,
                messageMapper,
                properties
        );
    }
}
