package io.github.atengk.solid.ext.portal.autoconfigure;

import com.fasterxml.jackson.databind.ObjectMapper;
import io.github.atengk.boot.flyway.spi.FlywayModuleRegistration;
import io.github.atengk.boot.storage.properties.StorageProperties;
import io.github.atengk.boot.storage.template.StorageOperations;
import io.github.atengk.boot.web.captcha.template.CaptchaTemplate;
import io.github.atengk.boot.web.properties.WebProperties;
import io.github.atengk.solid.common.properties.SolidTenantProperties;
import io.github.atengk.solid.common.spi.audit.AuditDiffService;
import io.github.atengk.solid.common.spi.extension.ExtensionFlywayConventions;
import io.github.atengk.solid.common.spi.extension.SolidExtensionDescriptor;
import io.github.atengk.solid.common.spi.message.MessageSendService;
import io.github.atengk.solid.common.spi.notice.NoticeSendService;
import io.github.atengk.solid.ext.portal.cache.PortalAntiSpamStore;
import io.github.atengk.solid.ext.portal.cache.PortalCacheEvictRegistrar;
import io.github.atengk.solid.ext.portal.cache.PortalCounterService;
import io.github.atengk.solid.ext.portal.cache.PortalPreviewTokenService;
import io.github.atengk.solid.ext.portal.cache.PortalSiteCacheService;
import io.github.atengk.solid.ext.portal.controller.PortalBlockAdminController;
import io.github.atengk.solid.ext.portal.controller.PortalCategoryAdminController;
import io.github.atengk.solid.ext.portal.controller.PortalDocAdminController;
import io.github.atengk.solid.ext.portal.controller.PortalDownloadAdminController;
import io.github.atengk.solid.ext.portal.controller.PortalEntryAdminController;
import io.github.atengk.solid.ext.portal.controller.PortalHostExtractor;
import io.github.atengk.solid.ext.portal.controller.PortalLeadAdminController;
import io.github.atengk.solid.ext.portal.controller.PortalLeadPublicController;
import io.github.atengk.solid.ext.portal.controller.PortalMediaAdminController;
import io.github.atengk.solid.ext.portal.controller.PortalPublicBootstrapController;
import io.github.atengk.solid.ext.portal.controller.PortalPublicContentController;
import io.github.atengk.solid.ext.portal.controller.PortalPublicDownloadController;
import io.github.atengk.solid.ext.portal.controller.PortalSiteAdminController;
import io.github.atengk.solid.ext.portal.guard.ExtPortalProdFailFastGuard;
import io.github.atengk.solid.ext.portal.job.ExtPortalCounterFlushJob;
import io.github.atengk.solid.ext.portal.job.ExtPortalSchedulePublishJob;
import io.github.atengk.solid.ext.portal.job.PortalClusterLockSupport;
import io.github.atengk.solid.ext.portal.mapper.ExtPortalCategoryMapper;
import io.github.atengk.solid.ext.portal.mapper.ExtPortalDownloadMapper;
import io.github.atengk.solid.ext.portal.mapper.ExtPortalEntryI18nMapper;
import io.github.atengk.solid.ext.portal.mapper.ExtPortalEntryMapper;
import io.github.atengk.solid.ext.portal.mapper.ExtPortalLeadLogMapper;
import io.github.atengk.solid.ext.portal.mapper.ExtPortalLeadMapper;
import io.github.atengk.solid.ext.portal.mapper.ExtPortalNavMapper;
import io.github.atengk.solid.ext.portal.mapper.ExtPortalPageBlockI18nMapper;
import io.github.atengk.solid.ext.portal.mapper.ExtPortalPageBlockMapper;
import io.github.atengk.solid.ext.portal.mapper.ExtPortalSiteDomainMapper;
import io.github.atengk.solid.ext.portal.mapper.ExtPortalSiteI18nMapper;
import io.github.atengk.solid.ext.portal.mapper.ExtPortalSiteMapper;
import io.github.atengk.solid.ext.portal.properties.SolidExtPortalProperties;
import io.github.atengk.solid.ext.portal.search.PortalSearchEngine;
import io.github.atengk.solid.ext.portal.search.SqlPortalSearchEngine;
import io.github.atengk.solid.ext.portal.service.PortalBlockAdminService;
import io.github.atengk.solid.ext.portal.service.PortalCategoryAdminService;
import io.github.atengk.solid.ext.portal.service.PortalDomainAdminService;
import io.github.atengk.solid.ext.portal.service.PortalDownloadAdminService;
import io.github.atengk.solid.ext.portal.service.PortalEntryAdminService;
import io.github.atengk.solid.ext.portal.service.PortalLeadAdminService;
import io.github.atengk.solid.ext.portal.service.PortalNavAdminService;
import io.github.atengk.solid.ext.portal.service.PortalPublicBootstrapService;
import io.github.atengk.solid.ext.portal.service.PortalPublicContentService;
import io.github.atengk.solid.ext.portal.service.PortalPublicDownloadService;
import io.github.atengk.solid.ext.portal.service.PortalPublicLeadService;
import io.github.atengk.solid.ext.portal.service.PortalSiteAdminService;
import io.github.atengk.solid.ext.portal.support.PortalAdminAccessSupport;
import io.github.atengk.solid.ext.portal.support.PortalBlockSchemaValidator;
import io.github.atengk.solid.ext.portal.support.PortalMediaStorageHelper;
import io.github.atengk.solid.ext.portal.support.PortalMediaUrlResolver;
import io.github.atengk.solid.ext.portal.support.PortalSiteResolver;
import io.github.atengk.solid.system.api.service.RemoteExtensionService;
import io.github.atengk.solid.system.api.service.RemoteRecipientService;
import io.github.atengk.solid.system.api.service.RemoteTenantService;
import org.mybatis.spring.annotation.MapperScan;
import org.redisson.api.RedissonClient;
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
import org.springframework.scheduling.annotation.EnableScheduling;

/**
 * 企业官网与多租户 CMS 内容门户扩展（{@code ext-portal}）自动装配配置：
 * 负责单开关零装配隔离、独立双库 Flyway {@code 300} 迁移、套餐门控扩展描述符、
 * 生产启动期 Fail-Fast 守卫、多租户安全解析/域名缓存/媒体上传/站点引导，
 * 以及 10 类受控首页区块、统一 6 类内容与帮助文档、草稿预览令牌、双库聚合检索、定时发布与异步计数全量组件注册。
 *
 * @author Ateng
 * @since 2026-12-31
 */
@AutoConfiguration(afterName = "com.baomidou.mybatisplus.autoconfigure.MybatisPlusAutoConfiguration")
@EnableConfigurationProperties(SolidExtPortalProperties.class)
public class ExtPortalAutoConfiguration {

    /**
     * 扩展唯一标识
     */
    public static final String EXTENSION_ID = "portal";

    /**
     * 门户扩展独立 Flyway 迁移模块执行顺序（顺位 300）
     */
    public static final int PORTAL_FLYWAY_ORDER = ExtensionFlywayConventions.DEFAULT_MODULE_ORDER + 200;

    /**
     * 可选 Redisson 集群任务短锁装配（优先生效，仅在类路径与容器同时存在 {@code RedissonClient} 时激活）。
     */
    @Configuration(proxyBeanMethods = false)
    @ConditionalOnProperty(prefix = "ateng.solid.ext.portal", name = "enabled", havingValue = "true")
    @ConditionalOnClass(name = "org.redisson.api.RedissonClient")
    static class RedissonPortalClusterLockConfiguration {

        @Bean
        @ConditionalOnBean(RedissonClient.class)
        @ConditionalOnMissingBean(PortalClusterLockSupport.class)
        public PortalClusterLockSupport redissonPortalClusterLockSupport(RedissonClient redissonClient) {
            return new PortalClusterLockSupport.RedissonLockSupport(redissonClient);
        }
    }

    /**
     * 仅当 {@code ateng.solid.ext.portal.enabled=true} 时激活门户扩展全部组件与定时任务。
     */
    @Configuration(proxyBeanMethods = false)
    @EnableScheduling
    @ConditionalOnProperty(prefix = "ateng.solid.ext.portal", name = "enabled", havingValue = "true")
    @MapperScan("io.github.atengk.solid.ext.portal.mapper")
    @Import({
            PortalSiteAdminController.class,
            PortalMediaAdminController.class,
            PortalBlockAdminController.class,
            PortalCategoryAdminController.class,
            PortalEntryAdminController.class,
            PortalDocAdminController.class,
            PortalDownloadAdminController.class,
            PortalLeadAdminController.class,
            PortalPublicBootstrapController.class,
            PortalPublicContentController.class,
            PortalPublicDownloadController.class,
            PortalLeadPublicController.class
    })
    static class EnabledPortalConfiguration {

        /**
         * 注册门户扩展唯一能力描述符（受租户套餐门控 {@code isTenantPackageGated = true}）。
         *
         * @return {@link SolidExtensionDescriptor}
         */
        @Bean
        public SolidExtensionDescriptor extPortalDescriptor() {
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

        /**
         * 注册门户扩展独立双库 Flyway 迁移模块（顺位 300，覆盖全部 12 张行级租户表）。
         *
         * @return {@link FlywayModuleRegistration}
         */
        @Bean
        @ConditionalOnClass(FlywayModuleRegistration.class)
        public FlywayModuleRegistration extPortalFlywayRegistration() {
            return FlywayModuleRegistration.builder(ExtensionFlywayConventions.moduleName(EXTENSION_ID))
                    .locations(ExtensionFlywayConventions.migrationLocation(EXTENSION_ID))
                    .table(ExtensionFlywayConventions.historyTableName(EXTENSION_ID))
                    .baselineOnMigrate(true)
                    .baselineVersion(ExtensionFlywayConventions.DEFAULT_BASELINE_VERSION)
                    .order(PORTAL_FLYWAY_ORDER)
                    .build();
        }

        /**
         * 注册生产环境启动期四项 Fail-Fast 安全守卫。
         */
        @Bean
        @ConditionalOnMissingBean
        public ExtPortalProdFailFastGuard extPortalProdFailFastGuard(
                SolidExtPortalProperties properties,
                Environment environment,
                ListableBeanFactory beanFactory,
                ObjectProvider<SolidTenantProperties> tenantPropertiesProvider,
                ObjectProvider<StorageProperties> storagePropertiesProvider,
                ObjectProvider<CaptchaTemplate> captchaTemplateProvider
        ) {
            return new ExtPortalProdFailFastGuard(
                    properties,
                    environment,
                    beanFactory,
                    tenantPropertiesProvider,
                    storagePropertiesProvider,
                    captchaTemplateProvider
            );
        }

        /**
         * 注册管理端工作租户与操作人上下文解析组件。
         */
        @Bean
        @ConditionalOnMissingBean
        public PortalAdminAccessSupport portalAdminAccessSupport(
                ObjectProvider<SolidTenantProperties> tenantPropertiesProvider
        ) {
            return new PortalAdminAccessSupport(tenantPropertiesProvider);
        }

        /**
         * 注册公开媒体与资料下载访问地址解析器。
         */
        @Bean
        @ConditionalOnMissingBean
        public PortalMediaUrlResolver portalMediaUrlResolver(
                ObjectProvider<StorageOperations> storageOperationsProvider,
                ObjectProvider<StorageProperties> storagePropertiesProvider,
                SolidExtPortalProperties properties
        ) {
            return new PortalMediaUrlResolver(storageOperationsProvider, storagePropertiesProvider, properties);
        }

        /**
         * 注册公开图片 5MB 安全上传与引用校验组件（禁裸 SVG）。
         */
        @Bean
        @ConditionalOnMissingBean
        public PortalMediaStorageHelper portalMediaStorageHelper(
                ObjectProvider<StorageOperations> storageOperationsProvider,
                PortalMediaUrlResolver mediaUrlResolver,
                SolidExtPortalProperties properties
        ) {
            return new PortalMediaStorageHelper(storageOperationsProvider, mediaUrlResolver, properties);
        }

        /**
         * 注册 10 类受控首页结构化区块强校验器与 URL/媒体键安全扫描器。
         */
        @Bean
        @ConditionalOnMissingBean
        public PortalBlockSchemaValidator portalBlockSchemaValidator(
                ObjectMapper objectMapper,
                PortalMediaStorageHelper mediaStorageHelper
        ) {
            return new PortalBlockSchemaValidator(objectMapper, mediaStorageHelper);
        }

        /**
         * 注册门户域名映射两级缓存与集群热驱逐协调服务。
         */
        @Bean
        @ConditionalOnMissingBean
        public PortalSiteCacheService portalSiteCacheService(
                ExtPortalSiteDomainMapper domainMapper,
                SolidExtPortalProperties properties,
                ObjectProvider<StringRedisTemplate> redisTemplateProvider
        ) {
            return new PortalSiteCacheService(domainMapper, properties, redisTemplateProvider);
        }

        /**
         * 按需注册 Redis Pub/Sub 集群缓存驱逐监听器（无 Redis 自动跳过）。
         */
        @Bean
        @ConditionalOnMissingBean
        @ConditionalOnClass(RedisMessageListenerContainer.class)
        public PortalCacheEvictRegistrar portalCacheEvictRegistrar(
                ObjectProvider<RedisMessageListenerContainer> containerProvider,
                PortalSiteCacheService cacheService
        ) {
            return new PortalCacheEvictRegistrar(containerProvider, cacheService);
        }

        /**
         * 注册 10 分钟可重复刷新只读草稿预览令牌（{@code ptk_}）服务。
         */
        @Bean
        @ConditionalOnMissingBean
        public PortalPreviewTokenService portalPreviewTokenService(
                SolidExtPortalProperties properties,
                ObjectProvider<StringRedisTemplate> redisTemplateProvider
        ) {
            return new PortalPreviewTokenService(properties, redisTemplateProvider);
        }

        /**
         * 注册公开阅读量与资料下载量异步计数累加及回库引擎。
         */
        @Bean
        @ConditionalOnMissingBean
        public PortalCounterService portalCounterService(
                ExtPortalEntryMapper entryMapper,
                ExtPortalDownloadMapper downloadMapper,
                ObjectProvider<StringRedisTemplate> redisTemplateProvider
        ) {
            return new PortalCounterService(entryMapper, downloadMapper, redisTemplateProvider);
        }

        /**
         * 注册公开下载 60 秒同 IP 去重窗与留资同联系方式小时级防轰炸频控存储。
         */
        @Bean
        @ConditionalOnMissingBean
        public PortalAntiSpamStore portalAntiSpamStore(
                SolidExtPortalProperties properties,
                ObjectProvider<StringRedisTemplate> redisTemplateProvider
        ) {
            return new PortalAntiSpamStore(properties, redisTemplateProvider);
        }

        /**
         * 注册 Web 边界授信主机名与兜底编码提取器。
         */
        @Bean
        @ConditionalOnMissingBean
        public PortalHostExtractor portalHostExtractor(
                ObjectProvider<WebProperties> webPropertiesProvider
        ) {
            return new PortalHostExtractor(webPropertiesProvider);
        }

        /**
         * 注册多租户防串站与双实时门控站点解析器。
         */
        @Bean
        @ConditionalOnMissingBean
        public PortalSiteResolver portalSiteResolver(
                ExtPortalSiteMapper siteMapper,
                PortalSiteCacheService cacheService,
                SolidExtPortalProperties properties,
                ObjectProvider<SolidTenantProperties> tenantPropertiesProvider,
                ObjectProvider<RemoteTenantService> remoteTenantServiceProvider,
                ObjectProvider<RemoteExtensionService> remoteExtensionServiceProvider,
                ObjectMapper objectMapper
        ) {
            return new PortalSiteResolver(
                    siteMapper,
                    cacheService,
                    properties,
                    tenantPropertiesProvider,
                    remoteTenantServiceProvider,
                    remoteExtensionServiceProvider,
                    objectMapper
            );
        }

        /**
         * 注册默认双库 ANSI {@code LIKE ESCAPE '!'} 门户 5 类聚合检索引擎（可由外部自定义 {@link PortalSearchEngine} 替换）。
         */
        @Bean
        @ConditionalOnMissingBean(PortalSearchEngine.class)
        public PortalSearchEngine sqlPortalSearchEngine(
                ExtPortalEntryMapper entryMapper,
                ExtPortalCategoryMapper categoryMapper,
                PortalMediaUrlResolver mediaUrlResolver,
                ObjectMapper objectMapper
        ) {
            return new SqlPortalSearchEngine(entryMapper, categoryMapper, mediaUrlResolver, objectMapper);
        }

        /**
         * 注册管理端站点配置治理服务。
         */
        @Bean
        @ConditionalOnMissingBean
        public PortalSiteAdminService portalSiteAdminService(
                ExtPortalSiteMapper siteMapper,
                ExtPortalSiteI18nMapper siteI18nMapper,
                PortalAdminAccessSupport accessSupport,
                PortalMediaStorageHelper mediaStorageHelper,
                PortalSiteCacheService cacheService,
                ObjectProvider<RemoteTenantService> remoteTenantServiceProvider,
                ObjectProvider<RemoteRecipientService> remoteRecipientServiceProvider,
                ObjectProvider<AuditDiffService> auditDiffServiceProvider,
                ObjectMapper objectMapper
        ) {
            return new PortalSiteAdminService(
                    siteMapper,
                    siteI18nMapper,
                    accessSupport,
                    mediaStorageHelper,
                    cacheService,
                    remoteTenantServiceProvider,
                    remoteRecipientServiceProvider,
                    auditDiffServiceProvider,
                    objectMapper
            );
        }

        /**
         * 注册管理端独立域名治理服务。
         */
        @Bean
        @ConditionalOnMissingBean
        public PortalDomainAdminService portalDomainAdminService(
                ExtPortalSiteDomainMapper domainMapper,
                PortalSiteAdminService siteAdminService,
                PortalAdminAccessSupport accessSupport,
                PortalSiteCacheService cacheService,
                SolidExtPortalProperties properties,
                ObjectProvider<AuditDiffService> auditDiffServiceProvider
        ) {
            return new PortalDomainAdminService(
                    domainMapper,
                    siteAdminService,
                    accessSupport,
                    cacheService,
                    properties,
                    auditDiffServiceProvider
            );
        }

        /**
         * 注册管理端两级导航树治理服务。
         */
        @Bean
        @ConditionalOnMissingBean
        public PortalNavAdminService portalNavAdminService(
                ExtPortalNavMapper navMapper,
                PortalSiteAdminService siteAdminService,
                PortalAdminAccessSupport accessSupport,
                ObjectMapper objectMapper
        ) {
            return new PortalNavAdminService(navMapper, siteAdminService, accessSupport, objectMapper);
        }

        /**
         * 注册管理端 10 类首页结构化区块与草稿预览令牌服务。
         */
        @Bean
        @ConditionalOnMissingBean
        public PortalBlockAdminService portalBlockAdminService(
                ExtPortalPageBlockMapper blockMapper,
                ExtPortalPageBlockI18nMapper blockI18nMapper,
                ExtPortalEntryMapper entryMapper,
                PortalSiteAdminService siteAdminService,
                PortalAdminAccessSupport accessSupport,
                PortalBlockSchemaValidator schemaValidator,
                PortalPreviewTokenService previewTokenService,
                PortalSiteCacheService cacheService,
                ObjectProvider<AuditDiffService> auditDiffServiceProvider,
                ObjectMapper objectMapper
        ) {
            return new PortalBlockAdminService(
                    blockMapper,
                    blockI18nMapper,
                    entryMapper,
                    siteAdminService,
                    accessSupport,
                    schemaValidator,
                    previewTokenService,
                    cacheService,
                    auditDiffServiceProvider,
                    objectMapper
            );
        }

        /**
         * 注册管理端分类与多级帮助文档目录树服务。
         */
        @Bean
        @ConditionalOnMissingBean
        public PortalCategoryAdminService portalCategoryAdminService(
                ExtPortalCategoryMapper categoryMapper,
                ExtPortalEntryMapper entryMapper,
                ExtPortalDownloadMapper downloadMapper,
                PortalSiteAdminService siteAdminService,
                PortalAdminAccessSupport accessSupport,
                PortalSiteCacheService cacheService,
                ObjectMapper objectMapper
        ) {
            return new PortalCategoryAdminService(
                    categoryMapper,
                    entryMapper,
                    downloadMapper,
                    siteAdminService,
                    accessSupport,
                    cacheService,
                    objectMapper
            );
        }

        /**
         * 注册管理端统一 6 类内容与帮助文档核心服务。
         */
        @Bean
        @ConditionalOnMissingBean
        public PortalEntryAdminService portalEntryAdminService(
                ExtPortalEntryMapper entryMapper,
                ExtPortalEntryI18nMapper entryI18nMapper,
                ExtPortalCategoryMapper categoryMapper,
                PortalSiteAdminService siteAdminService,
                PortalAdminAccessSupport accessSupport,
                PortalMediaStorageHelper mediaStorageHelper,
                PortalBlockSchemaValidator schemaValidator,
                PortalSiteCacheService cacheService,
                ObjectProvider<AuditDiffService> auditDiffServiceProvider,
                ObjectMapper objectMapper
        ) {
            return new PortalEntryAdminService(
                    entryMapper,
                    entryI18nMapper,
                    categoryMapper,
                    siteAdminService,
                    accessSupport,
                    mediaStorageHelper,
                    schemaValidator,
                    cacheService,
                    auditDiffServiceProvider,
                    objectMapper
            );
        }

        /**
         * 注册管理端公开资料 50MB 流式上传与台账治理服务。
         */
        @Bean
        @ConditionalOnMissingBean
        public PortalDownloadAdminService portalDownloadAdminService(
                ExtPortalDownloadMapper downloadMapper,
                ExtPortalCategoryMapper categoryMapper,
                PortalSiteAdminService siteAdminService,
                PortalAdminAccessSupport accessSupport,
                PortalMediaStorageHelper mediaStorageHelper,
                PortalSiteCacheService cacheService,
                ObjectMapper objectMapper
        ) {
            return new PortalDownloadAdminService(
                    downloadMapper,
                    categoryMapper,
                    siteAdminService,
                    accessSupport,
                    mediaStorageHelper,
                    cacheService,
                    objectMapper
            );
        }

        /**
         * 注册管理端商机留资脱敏治理、选人与 Fesod 导出服务。
         */
        @Bean
        @ConditionalOnMissingBean
        public PortalLeadAdminService portalLeadAdminService(
                ExtPortalLeadMapper leadMapper,
                ExtPortalLeadLogMapper leadLogMapper,
                PortalAdminAccessSupport accessSupport,
                SolidExtPortalProperties properties,
                ObjectProvider<RemoteRecipientService> remoteRecipientServiceProvider
        ) {
            return new PortalLeadAdminService(
                    leadMapper,
                    leadLogMapper,
                    accessSupport,
                    properties,
                    remoteRecipientServiceProvider
            );
        }

        /**
         * 注册公开资料列表与下载链接签发服务（含 60 秒单 IP 去重计数）。
         */
        @Bean
        @ConditionalOnMissingBean
        public PortalPublicDownloadService portalPublicDownloadService(
                PortalSiteResolver siteResolver,
                ExtPortalDownloadMapper downloadMapper,
                ExtPortalCategoryMapper categoryMapper,
                PortalMediaUrlResolver mediaUrlResolver,
                PortalAntiSpamStore antiSpamStore,
                PortalCounterService counterService,
                ObjectMapper objectMapper
        ) {
            return new PortalPublicDownloadService(
                    siteResolver,
                    downloadMapper,
                    categoryMapper,
                    mediaUrlResolver,
                    antiSpamStore,
                    counterService,
                    objectMapper
            );
        }

        /**
         * 注册公开匿名商机留资、场景隔离验证码与双通知弱联动服务。
         */
        @Bean
        @ConditionalOnMissingBean
        public PortalPublicLeadService portalPublicLeadService(
                PortalSiteResolver siteResolver,
                SolidExtPortalProperties properties,
                ObjectProvider<CaptchaTemplate> captchaTemplateProvider,
                PortalAntiSpamStore antiSpamStore,
                PortalSiteCacheService cacheService,
                ExtPortalLeadMapper leadMapper,
                ExtPortalLeadLogMapper leadLogMapper,
                ExtPortalEntryMapper entryMapper,
                ObjectProvider<NoticeSendService> noticeSendServiceProvider,
                ObjectProvider<MessageSendService> messageSendServiceProvider,
                ObjectMapper objectMapper
        ) {
            return new PortalPublicLeadService(
                    siteResolver,
                    properties,
                    captchaTemplateProvider,
                    antiSpamStore,
                    cacheService,
                    leadMapper,
                    leadLogMapper,
                    entryMapper,
                    noticeSendServiceProvider,
                    messageSendServiceProvider,
                    objectMapper
            );
        }

        /**
         * 注册公开引导接口聚合服务（支持草稿预览令牌旁路维护态）。
         */
        @Bean
        @ConditionalOnMissingBean
        public PortalPublicBootstrapService portalPublicBootstrapService(
                PortalSiteResolver siteResolver,
                PortalPreviewTokenService previewTokenService,
                ExtPortalSiteI18nMapper siteI18nMapper,
                ExtPortalNavMapper navMapper,
                PortalNavAdminService navAdminService,
                PortalMediaUrlResolver mediaUrlResolver,
                SolidExtPortalProperties properties,
                ObjectMapper objectMapper
        ) {
            return new PortalPublicBootstrapService(
                    siteResolver,
                    previewTokenService,
                    siteI18nMapper,
                    navMapper,
                    navAdminService,
                    mediaUrlResolver,
                    properties,
                    objectMapper
            );
        }

        /**
         * 注册公开 7 项内容、首页编排、文档树、聚合搜索与 Sitemap 聚合只读服务。
         */
        @Bean
        @ConditionalOnMissingBean
        public PortalPublicContentService portalPublicContentService(
                PortalSiteResolver siteResolver,
                PortalPreviewTokenService previewTokenService,
                PortalCounterService counterService,
                PortalSearchEngine searchEngine,
                PortalMediaUrlResolver mediaUrlResolver,
                PortalBlockSchemaValidator schemaValidator,
                ExtPortalPageBlockMapper blockMapper,
                ExtPortalPageBlockI18nMapper blockI18nMapper,
                ExtPortalCategoryMapper categoryMapper,
                ExtPortalEntryMapper entryMapper,
                ExtPortalEntryI18nMapper entryI18nMapper,
                ExtPortalDownloadMapper downloadMapper,
                ObjectMapper objectMapper
        ) {
            return new PortalPublicContentService(
                    siteResolver,
                    previewTokenService,
                    counterService,
                    searchEngine,
                    mediaUrlResolver,
                    schemaValidator,
                    blockMapper,
                    blockI18nMapper,
                    categoryMapper,
                    entryMapper,
                    entryI18nMapper,
                    downloadMapper,
                    objectMapper
            );
        }

        /**
         * 单机默认任务短锁放行实现（当未装配 Redisson 分布式锁时兜底激活）。
         */
        @Bean
        @ConditionalOnMissingBean(PortalClusterLockSupport.class)
        public PortalClusterLockSupport localPortalClusterLockSupport() {
            return new PortalClusterLockSupport.LocalNoopLockSupport();
        }

        /**
         * 注册每 60 秒跨租户定时发布扫表引擎。
         */
        @Bean
        @ConditionalOnMissingBean
        public ExtPortalSchedulePublishJob extPortalSchedulePublishJob(
                ExtPortalEntryMapper entryMapper,
                ExtPortalSiteMapper siteMapper,
                PortalSiteResolver siteResolver,
                PortalSiteCacheService cacheService,
                PortalClusterLockSupport lockSupport
        ) {
            return new ExtPortalSchedulePublishJob(entryMapper, siteMapper, siteResolver, cacheService, lockSupport);
        }

        /**
         * 注册每 60 秒异步计数定时刷库引擎。
         */
        @Bean
        @ConditionalOnMissingBean
        public ExtPortalCounterFlushJob extPortalCounterFlushJob(PortalCounterService counterService) {
            return new ExtPortalCounterFlushJob(counterService);
        }
    }
}
