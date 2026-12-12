package io.github.atengk.solid.ext.open.platform.autoconfigure;

import io.github.atengk.boot.flyway.spi.FlywayModuleRegistration;
import io.github.atengk.boot.web.idempotent.store.IdempotentKeyStore;
import io.github.atengk.boot.web.ratelimit.store.RateLimiterStore;
import io.github.atengk.solid.common.properties.SolidTenantProperties;
import io.github.atengk.solid.common.spi.extension.ExtensionFlywayConventions;
import io.github.atengk.solid.common.spi.extension.SolidExtensionDescriptor;
import io.github.atengk.solid.common.spi.open.OpenPlatformScopeDescriptor;
import io.github.atengk.solid.common.spi.open.OpenWebhookEventDescriptor;
import io.github.atengk.solid.ext.open.platform.controller.OpenAppController;
import io.github.atengk.solid.ext.open.platform.controller.OpenCallLogController;
import io.github.atengk.solid.ext.open.platform.controller.OpenPingController;
import io.github.atengk.solid.ext.open.platform.controller.OpenPlatformMetadataController;
import io.github.atengk.solid.ext.open.platform.mapper.ExtOpenAppMapper;
import io.github.atengk.solid.ext.open.platform.mapper.ExtOpenCallLogMapper;
import io.github.atengk.solid.ext.open.platform.mapper.ExtOpenWebhookMapper;
import io.github.atengk.solid.ext.open.platform.properties.SolidExtOpenPlatformProperties;
import io.github.atengk.solid.ext.open.platform.service.OpenAppManageService;
import io.github.atengk.solid.ext.open.platform.service.OpenCallLogService;
import io.github.atengk.solid.ext.open.platform.support.BuiltinOpenPlatformScopeDescriptor;
import io.github.atengk.solid.ext.open.platform.support.OpenPlatformCacheEvictRegistrar;
import io.github.atengk.solid.ext.open.platform.support.OpenPlatformCacheService;
import io.github.atengk.solid.ext.open.platform.support.OpenPlatformNonceRateLimitSupport;
import io.github.atengk.solid.ext.open.platform.support.OpenPlatformScopeRegistry;
import io.github.atengk.solid.ext.open.platform.web.OpenPlatformAuthFilter;
import io.github.atengk.solid.ext.open.platform.web.OpenPlatformScopeInterceptor;
import io.github.atengk.solid.ext.open.platform.web.OpenPlatformWebMvcConfigurer;
import io.github.atengk.solid.system.api.service.RemoteTenantService;
import org.mybatis.spring.annotation.MapperScan;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnClass;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.boot.autoconfigure.condition.ConditionalOnWebApplication;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.boot.web.servlet.FilterRegistrationBean;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.core.Ordered;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.listener.RedisMessageListenerContainer;
import org.springframework.scheduling.concurrent.ThreadPoolTaskExecutor;

import java.util.List;
import java.util.concurrent.Executor;

/**
 * {@code ext-open-platform} 开放平台与出站 Webhook 扩展自动装配入口。
 * <p>
 * 仅在 {@code ateng.solid.ext.open-platform.enabled=true} 时激活，同时同源装配至单体（{@code bootstrap}）
 * 与微服务系统壳（{@code cloud-system}），按规范顺位 {@code 150} 注册双库独立 Flyway 迁移与能力描述符。
 * </p>
 *
 * @author Ateng
 * @since 2026-12-12
 */
@AutoConfiguration(afterName = {
        "com.baomidou.mybatisplus.autoconfigure.MybatisPlusAutoConfiguration",
        "io.github.atengk.boot.webhook.autoconfigure.AtengWebhookAutoConfiguration",
        "io.github.atengk.solid.common.autoconfigure.OpenPlatformCommonAutoConfiguration"
})
@ConditionalOnProperty(prefix = "ateng.solid.ext.open-platform", name = "enabled", havingValue = "true")
@EnableConfigurationProperties(SolidExtOpenPlatformProperties.class)
@MapperScan("io.github.atengk.solid.ext.open.platform.mapper")
@Import({
        OpenPingController.class,
        OpenPlatformMetadataController.class,
        OpenAppController.class,
        OpenCallLogController.class
})
public class ExtOpenPlatformAutoConfiguration {

    /**
     * 扩展唯一标识（与开发期接口文档扩展 {@code openapi} 彻底隔离）
     */
    public static final String EXTENSION_ID = "open-platform";

    /**
     * 开放平台独立 Flyway 迁移执行顺位
     */
    public static final int OPEN_PLATFORM_FLYWAY_ORDER = ExtensionFlywayConventions.DEFAULT_MODULE_ORDER + 50;

    /**
     * 注册开放平台同库双生态独立 Flyway 迁移模块（历史表自动免租户，4 张业务/日志表保持受行级租户隔离）。
     *
     * @return {@link FlywayModuleRegistration}
     */
    @Bean
    @ConditionalOnClass(FlywayModuleRegistration.class)
    public FlywayModuleRegistration extOpenPlatformFlywayRegistration() {
        return FlywayModuleRegistration.builder(ExtensionFlywayConventions.moduleName(EXTENSION_ID))
                .locations(ExtensionFlywayConventions.migrationLocation(EXTENSION_ID))
                .table(ExtensionFlywayConventions.historyTableName(EXTENSION_ID))
                .baselineOnMigrate(true)
                .baselineVersion(ExtensionFlywayConventions.DEFAULT_BASELINE_VERSION)
                .order(OPEN_PLATFORM_FLYWAY_ORDER)
                .build();
    }

    /**
     * 注册开放平台能力描述符 Bean：登录前零暴露、支持双形态前端访问并受租户套餐门禁管控。
     *
     * @return {@link SolidExtensionDescriptor}
     */
    @Bean
    @ConditionalOnMissingBean(name = "extOpenPlatformDescriptor")
    public SolidExtensionDescriptor extOpenPlatformDescriptor() {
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
     * 注册内置开放平台连通性探针 Scope 目录声明器。
     *
     * @return {@link BuiltinOpenPlatformScopeDescriptor}
     */
    @Bean
    @ConditionalOnMissingBean
    public BuiltinOpenPlatformScopeDescriptor builtinOpenPlatformScopeDescriptor() {
        return new BuiltinOpenPlatformScopeDescriptor();
    }

    /**
     * 注册开放平台 Scope 与 Webhook 事件目录聚合中心。
     *
     * @param scopeDescriptorsProvider Scope 目录 SPI 集合提供器
     * @param eventDescriptorsProvider Webhook 事件目录 SPI 集合提供器
     * @return {@link OpenPlatformScopeRegistry}
     */
    @Bean
    @ConditionalOnMissingBean
    public OpenPlatformScopeRegistry openPlatformScopeRegistry(
            ObjectProvider<List<OpenPlatformScopeDescriptor>> scopeDescriptorsProvider,
            ObjectProvider<List<OpenWebhookEventDescriptor>> eventDescriptorsProvider
    ) {
        return new OpenPlatformScopeRegistry(scopeDescriptorsProvider, eventDescriptorsProvider);
    }

    /**
     * 注册开放平台热点应用本地缓存与 Redis Pub/Sub 集群驱逐服务。
     *
     * @param extOpenAppMapper      应用 Mapper
     * @param properties            开放平台配置属性
     * @param redisTemplateProvider 可选 Redis 模板提供器
     * @return {@link OpenPlatformCacheService}
     */
    @Bean
    @ConditionalOnMissingBean
    public OpenPlatformCacheService openPlatformCacheService(
            ExtOpenAppMapper extOpenAppMapper,
            SolidExtOpenPlatformProperties properties,
            ObjectProvider<StringRedisTemplate> redisTemplateProvider
    ) {
        return new OpenPlatformCacheService(extOpenAppMapper, properties, redisTemplateProvider);
    }

    /**
     * 注册 Redis Pub/Sub 集群缓存驱逐消息订阅器（存在容器 {@link RedisMessageListenerContainer} 时自动订阅）。
     *
     * @param containerProvider 消息监听容器提供器
     * @param cacheService      缓存协调服务
     * @return {@link OpenPlatformCacheEvictRegistrar}
     */
    @Bean
    @ConditionalOnMissingBean
    public OpenPlatformCacheEvictRegistrar openPlatformCacheEvictRegistrar(
            ObjectProvider<RedisMessageListenerContainer> containerProvider,
            OpenPlatformCacheService cacheService
    ) {
        return new OpenPlatformCacheEvictRegistrar(containerProvider, cacheService);
    }

    /**
     * 注册入站 Nonce 防重放（Fail-Closed）与单应用动态限流协调器。
     *
     * @param properties                  开放平台配置属性
     * @param idempotentKeyStoreProvider  幂等键存储提供器
     * @param rateLimiterStoreProvider    限流存储提供器
     * @param stringRedisTemplateProvider 可选 Redis 模板提供器
     * @return {@link OpenPlatformNonceRateLimitSupport}
     */
    @Bean
    @ConditionalOnMissingBean
    public OpenPlatformNonceRateLimitSupport openPlatformNonceRateLimitSupport(
            SolidExtOpenPlatformProperties properties,
            ObjectProvider<IdempotentKeyStore> idempotentKeyStoreProvider,
            ObjectProvider<RateLimiterStore> rateLimiterStoreProvider,
            ObjectProvider<StringRedisTemplate> stringRedisTemplateProvider
    ) {
        return new OpenPlatformNonceRateLimitSupport(
                properties,
                idempotentKeyStoreProvider,
                rateLimiterStoreProvider,
                stringRedisTemplateProvider
        );
    }

    /**
     * 注册入站调用审计日志专用异步线程池（停机时等待积压日志写完，最多等待 5 秒）。
     *
     * @return 异步日志写入执行器
     */
    @Bean("extOpenPlatformCallLogExecutor")
    @ConditionalOnMissingBean(name = "extOpenPlatformCallLogExecutor")
    public ThreadPoolTaskExecutor extOpenPlatformCallLogExecutor() {
        ThreadPoolTaskExecutor executor = new ThreadPoolTaskExecutor();
        executor.setCorePoolSize(2);
        executor.setMaxPoolSize(4);
        executor.setQueueCapacity(1000);
        executor.setThreadNamePrefix("ext-open-call-log-");
        executor.setWaitForTasksToCompleteOnShutdown(true);
        executor.setAwaitTerminationSeconds(5);
        executor.initialize();
        return executor;
    }

    /**
     * 注册入站开放 API 调用审计日志服务。
     *
     * @param callLogMapper            调用日志 Mapper
     * @param appMapper                开放应用 Mapper
     * @param tenantPropertiesProvider 多租户配置属性提供器
     * @param callLogExecutor          调用日志异步执行器
     * @return {@link OpenCallLogService}
     */
    @Bean
    @ConditionalOnMissingBean
    public OpenCallLogService openCallLogService(
            ExtOpenCallLogMapper callLogMapper,
            ExtOpenAppMapper appMapper,
            ObjectProvider<SolidTenantProperties> tenantPropertiesProvider,
            @Qualifier("extOpenPlatformCallLogExecutor") Executor callLogExecutor
    ) {
        return new OpenCallLogService(callLogMapper, appMapper, tenantPropertiesProvider, callLogExecutor);
    }

    /**
     * 注册开放平台入站应用管理服务。
     *
     * @param extOpenAppMapper         开放应用 Mapper
     * @param extOpenWebhookMapper     Webhook 订阅 Mapper（用于软删应用解绑 app_id）
     * @param scopeRegistry            目录聚合注册中心
     * @param cacheService             热点缓存服务
     * @param properties               开放平台配置属性
     * @param tenantPropertiesProvider 多租户配置属性提供器
     * @return {@link OpenAppManageService}
     */
    @Bean
    @ConditionalOnMissingBean
    public OpenAppManageService openAppManageService(
            ExtOpenAppMapper extOpenAppMapper,
            ExtOpenWebhookMapper extOpenWebhookMapper,
            OpenPlatformScopeRegistry scopeRegistry,
            OpenPlatformCacheService cacheService,
            SolidExtOpenPlatformProperties properties,
            ObjectProvider<SolidTenantProperties> tenantPropertiesProvider
    ) {
        return new OpenAppManageService(
                extOpenAppMapper,
                extOpenWebhookMapper,
                scopeRegistry,
                cacheService,
                properties,
                tenantPropertiesProvider
        );
    }

    /**
     * 注册开放平台入站路径级 {@code /open/*} 验签认证过滤器（严格仅挂载于 {@code /open/*}）。
     *
     * @param properties                  开放平台配置属性
     * @param cacheService                热点应用缓存服务
     * @param nonceRateLimitSupport       防重放与动态限流协调器
     * @param callLogService              调用审计日志服务
     * @param remoteTenantServiceProvider 租户可用性远程契约提供器
     * @return 过滤器注册描述 Bean
     */
    @Bean
    @ConditionalOnWebApplication(type = ConditionalOnWebApplication.Type.SERVLET)
    @ConditionalOnMissingBean(name = "openPlatformAuthFilterRegistration")
    public FilterRegistrationBean<OpenPlatformAuthFilter> openPlatformAuthFilterRegistration(
            SolidExtOpenPlatformProperties properties,
            OpenPlatformCacheService cacheService,
            OpenPlatformNonceRateLimitSupport nonceRateLimitSupport,
            OpenCallLogService callLogService,
            ObjectProvider<RemoteTenantService> remoteTenantServiceProvider
    ) {
        OpenPlatformAuthFilter filter = new OpenPlatformAuthFilter(
                properties,
                cacheService,
                nonceRateLimitSupport,
                callLogService,
                remoteTenantServiceProvider
        );
        FilterRegistrationBean<OpenPlatformAuthFilter> registration = new FilterRegistrationBean<>(filter);
        registration.setName("extOpenPlatformAuthFilter");
        registration.addUrlPatterns("/open/*");
        registration.setOrder(Ordered.HIGHEST_PRECEDENCE + 200);
        return registration;
    }

    /**
     * 注册入站开放 API 路径级 Scope 授权拦截器。
     *
     * @return {@link OpenPlatformScopeInterceptor}
     */
    @Bean
    @ConditionalOnWebApplication(type = ConditionalOnWebApplication.Type.SERVLET)
    @ConditionalOnMissingBean
    public OpenPlatformScopeInterceptor openPlatformScopeInterceptor() {
        return new OpenPlatformScopeInterceptor();
    }

    /**
     * 注册开放平台 MVC 拦截器配置器。
     *
     * @param openPlatformScopeInterceptor 开放 API Scope 拦截器
     * @return {@link OpenPlatformWebMvcConfigurer}
     */
    @Bean
    @ConditionalOnWebApplication(type = ConditionalOnWebApplication.Type.SERVLET)
    @ConditionalOnMissingBean
    public OpenPlatformWebMvcConfigurer openPlatformWebMvcConfigurer(
            OpenPlatformScopeInterceptor openPlatformScopeInterceptor
    ) {
        return new OpenPlatformWebMvcConfigurer(openPlatformScopeInterceptor);
    }
}
