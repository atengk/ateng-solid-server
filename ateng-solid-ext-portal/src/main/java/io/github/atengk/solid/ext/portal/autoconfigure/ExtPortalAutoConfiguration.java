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
import io.github.atengk.solid.ext.portal.cache.PortalCacheEvictRegistrar;
import io.github.atengk.solid.ext.portal.cache.PortalSiteCacheService;
import io.github.atengk.solid.ext.portal.controller.PortalHostExtractor;
import io.github.atengk.solid.ext.portal.controller.PortalMediaAdminController;
import io.github.atengk.solid.ext.portal.controller.PortalPublicBootstrapController;
import io.github.atengk.solid.ext.portal.controller.PortalSiteAdminController;
import io.github.atengk.solid.ext.portal.guard.ExtPortalProdFailFastGuard;
import io.github.atengk.solid.ext.portal.mapper.ExtPortalNavMapper;
import io.github.atengk.solid.ext.portal.mapper.ExtPortalSiteDomainMapper;
import io.github.atengk.solid.ext.portal.mapper.ExtPortalSiteI18nMapper;
import io.github.atengk.solid.ext.portal.mapper.ExtPortalSiteMapper;
import io.github.atengk.solid.ext.portal.properties.SolidExtPortalProperties;
import io.github.atengk.solid.ext.portal.service.PortalDomainAdminService;
import io.github.atengk.solid.ext.portal.service.PortalNavAdminService;
import io.github.atengk.solid.ext.portal.service.PortalPublicBootstrapService;
import io.github.atengk.solid.ext.portal.service.PortalSiteAdminService;
import io.github.atengk.solid.ext.portal.support.PortalAdminAccessSupport;
import io.github.atengk.solid.ext.portal.support.PortalMediaStorageHelper;
import io.github.atengk.solid.ext.portal.support.PortalMediaUrlResolver;
import io.github.atengk.solid.ext.portal.support.PortalSiteResolver;
import io.github.atengk.solid.system.api.service.RemoteExtensionService;
import io.github.atengk.solid.system.api.service.RemoteTenantService;
import org.mybatis.spring.annotation.MapperScan;
import org.springframework.beans.factory.ListableBeanFactory;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.boot.autoconfigure.AutoConfiguration;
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
 * 企业官网与多租户 CMS 内容门户扩展（{@code ext-portal}）自动装配配置：
 * 负责单开关零装配隔离、独立双库 Flyway {@code 300} 迁移、套餐门控扩展描述符、
 * 生产启动期 Fail-Fast 守卫以及多租户安全解析/域名缓存/媒体上传/站点引导全量组件注册。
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
     * 仅当 {@code ateng.solid.ext.portal.enabled=true} 时激活门户扩展全部组件。
     */
    @Configuration(proxyBeanMethods = false)
    @ConditionalOnProperty(prefix = "ateng.solid.ext.portal", name = "enabled", havingValue = "true")
    @MapperScan("io.github.atengk.solid.ext.portal.mapper")
    @Import({
            PortalSiteAdminController.class,
            PortalMediaAdminController.class,
            PortalPublicBootstrapController.class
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
         * 注册公开引导接口聚合服务。
         */
        @Bean
        @ConditionalOnMissingBean
        public PortalPublicBootstrapService portalPublicBootstrapService(
                PortalSiteResolver siteResolver,
                ExtPortalSiteI18nMapper siteI18nMapper,
                ExtPortalNavMapper navMapper,
                PortalNavAdminService navAdminService,
                PortalMediaUrlResolver mediaUrlResolver,
                SolidExtPortalProperties properties,
                ObjectMapper objectMapper
        ) {
            return new PortalPublicBootstrapService(
                    siteResolver,
                    siteI18nMapper,
                    navMapper,
                    navAdminService,
                    mediaUrlResolver,
                    properties,
                    objectMapper
            );
        }
    }
}
