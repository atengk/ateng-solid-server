package io.github.atengk.solid.ext.screen.autoconfigure;

import io.github.atengk.boot.flyway.spi.FlywayModuleRegistration;
import io.github.atengk.boot.realtime.auth.RealtimeHandshakeTicketService;
import io.github.atengk.boot.realtime.group.RealtimeGroupManager;
import io.github.atengk.boot.realtime.template.RealtimeTemplate;
import io.github.atengk.boot.satoken.spi.SaTokenWhitelistProvider;
import io.github.atengk.solid.common.properties.SolidTenantProperties;
import io.github.atengk.solid.common.spi.extension.ExtensionFlywayConventions;
import io.github.atengk.solid.common.spi.extension.SolidExtensionDescriptor;
import io.github.atengk.solid.common.spi.screen.SolidMetricDataProvider;
import io.github.atengk.solid.ext.screen.controller.ScreenAdminController;
import io.github.atengk.solid.ext.screen.controller.ScreenPublicController;
import io.github.atengk.solid.ext.screen.guard.ExtScreenProdFailFastGuard;
import io.github.atengk.solid.ext.screen.mapper.ExtScreenMapper;
import io.github.atengk.solid.ext.screen.mapper.ExtScreenShareMapper;
import io.github.atengk.solid.ext.screen.metric.DemoScreenMetricDataProvider;
import io.github.atengk.solid.ext.screen.properties.SolidExtScreenProperties;
import io.github.atengk.solid.ext.screen.realtime.RealtimeScreenMetricPublisher;
import io.github.atengk.solid.ext.screen.realtime.ScreenClusterLockSupport;
import io.github.atengk.solid.ext.screen.realtime.ScreenMetricSamplingScheduler;
import io.github.atengk.solid.ext.screen.realtime.ScreenRealtimeCoordinator;
import io.github.atengk.solid.ext.screen.realtime.ScreenRealtimeGroupAuthProvider;
import io.github.atengk.solid.ext.screen.service.ScreenManageService;
import io.github.atengk.solid.ext.screen.service.ScreenMetricQueryService;
import io.github.atengk.solid.ext.screen.service.ScreenPublicService;
import io.github.atengk.solid.ext.screen.service.ScreenShareManageService;
import io.github.atengk.solid.ext.screen.support.RedisShareKvBackend;
import io.github.atengk.solid.ext.screen.support.ScreenActiveGroupTracker;
import io.github.atengk.solid.ext.screen.support.ScreenLifecycleHook;
import io.github.atengk.solid.ext.screen.support.ScreenMetricRegistry;
import io.github.atengk.solid.ext.screen.support.ScreenRealtimeBridge;
import io.github.atengk.solid.ext.screen.support.ScreenSchemaValidator;
import io.github.atengk.solid.ext.screen.support.ScreenShareStateStore;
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
import org.springframework.scheduling.annotation.EnableScheduling;

import java.time.Clock;
import java.util.List;
import java.util.Set;

/**
 * {@code ext-screen} 实时数据大屏中心与受控免登投屏扩展自动装配入口。
 * <p>
 * 仅在 {@code ateng.solid.ext.screen.enabled=true} 时激活，同源装配至单体（{@code bootstrap}）
 * 与微服务系统壳（{@code cloud-system}），按规范顺位 {@code 160} 注册双库独立 Flyway 迁移与能力描述符。
 * </p>
 *
 * @author Ateng
 * @since 2026-12-12
 */
@AutoConfiguration(
        beforeName = "io.github.atengk.solid.common.autoconfigure.ScreenCommonAutoConfiguration",
        afterName = {
                "com.baomidou.mybatisplus.autoconfigure.MybatisPlusAutoConfiguration",
                "io.github.atengk.boot.realtime.autoconfigure.AtengRealtimeAutoConfiguration"
        }
)
@ConditionalOnProperty(prefix = "ateng.solid.ext.screen", name = "enabled", havingValue = "true")
@EnableConfigurationProperties(SolidExtScreenProperties.class)
@MapperScan("io.github.atengk.solid.ext.screen.mapper")
@Import({
        ScreenAdminController.class,
        ScreenPublicController.class
})
public class ExtScreenAutoConfiguration {

    /**
     * 扩展唯一标识
     */
    public static final String EXTENSION_ID = "screen";

    /**
     * 实时大屏独立 Flyway 迁移执行顺位
     */
    public static final int SCREEN_FLYWAY_ORDER = ExtensionFlywayConventions.DEFAULT_MODULE_ORDER + 60;

    /**
     * 注册实时数据大屏同库双生态独立 Flyway 迁移模块（历史表自动免租户，2 张业务表保持受行级租户隔离）。
     *
     * @return {@link FlywayModuleRegistration}
     */
    @Bean
    @ConditionalOnClass(FlywayModuleRegistration.class)
    public FlywayModuleRegistration extScreenFlywayRegistration() {
        return FlywayModuleRegistration.builder(ExtensionFlywayConventions.moduleName(EXTENSION_ID))
                .locations(ExtensionFlywayConventions.migrationLocation(EXTENSION_ID))
                .table(ExtensionFlywayConventions.historyTableName(EXTENSION_ID))
                .baselineOnMigrate(true)
                .baselineVersion(ExtensionFlywayConventions.DEFAULT_BASELINE_VERSION)
                .order(SCREEN_FLYWAY_ORDER)
                .build();
    }

    /**
     * 注册实时数据大屏能力描述符 Bean：登录前零暴露、支持双形态前端访问并受租户套餐门禁管控。
     *
     * @return {@link SolidExtensionDescriptor}
     */
    @Bean
    @ConditionalOnMissingBean(name = "extScreenDescriptor")
    public SolidExtensionDescriptor extScreenDescriptor() {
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
     * 仅在开启演示指标开关时注册内置 4 项零副作用演示指标提供者。
     *
     * @param clockProvider 可选确定性时钟提供器
     * @return {@link DemoScreenMetricDataProvider}
     */
    @Bean
    @ConditionalOnMissingBean
    @ConditionalOnProperty(prefix = "ateng.solid.ext.screen", name = "demo-metrics-enabled", havingValue = "true")
    public DemoScreenMetricDataProvider demoScreenMetricDataProvider(ObjectProvider<Clock> clockProvider) {
        return new DemoScreenMetricDataProvider(clockProvider.getIfAvailable(Clock::systemDefaultZone));
    }

    /**
     * 注册大屏白名单指标聚合中心（启动期检测重复 {@code metricCode} 立即 Fail-Fast）。
     *
     * @param providersProvider 容器内全部指标提供者
     * @return {@link ScreenMetricRegistry}
     */
    @Bean
    @ConditionalOnMissingBean
    public ScreenMetricRegistry screenMetricRegistry(
            ObjectProvider<List<SolidMetricDataProvider>> providersProvider
    ) {
        return new ScreenMetricRegistry(providersProvider);
    }

    /**
     * 注册 {@code ScreenSchema v1} 强类型画布与安全校验器。
     *
     * @param properties     大屏扩展配置属性
     * @param metricRegistry 白名单指标注册表
     * @return {@link ScreenSchemaValidator}
     */
    @Bean
    @ConditionalOnMissingBean
    public ScreenSchemaValidator screenSchemaValidator(
            SolidExtScreenProperties properties,
            ScreenMetricRegistry metricRegistry
    ) {
        return new ScreenSchemaValidator(properties, metricRegistry);
    }

    /**
     * 注册大屏指标目录聚合、按需预览与首帧快照采样服务。
     *
     * @param metricRegistry 白名单指标注册表
     * @param properties     大屏扩展配置属性
     * @param clockProvider  可选确定性时钟提供器
     * @return {@link ScreenMetricQueryService}
     */
    @Bean
    @ConditionalOnMissingBean
    public ScreenMetricQueryService screenMetricQueryService(
            ScreenMetricRegistry metricRegistry,
            SolidExtScreenProperties properties,
            ObjectProvider<SolidTenantProperties> tenantPropertiesProvider,
            ObjectProvider<Clock> clockProvider
    ) {
        return new ScreenMetricQueryService(
                metricRegistry,
                properties,
                tenantPropertiesProvider,
                clockProvider.getIfAvailable(Clock::systemDefaultZone)
        );
    }

    /**
     * 注册实时数据大屏全生命周期管理核心服务。
     *
     * @param extScreenMapper         大屏主表 Mapper
     * @param extScreenShareMapper    投屏分享 Mapper
     * @param schemaValidator         画布 Schema 校验器
     * @param metricQueryService      指标采集服务
     * @param properties              大屏扩展配置属性
     * @param tenantPropertiesProvider 多租户全局属性提供器
     * @param lifecycleHooksProvider  可选大屏生命周期协同钩子集合
     * @param clockProvider           可选确定性时钟提供器
     * @return {@link ScreenManageService}
     */
    @Bean
    @ConditionalOnMissingBean
    public ScreenManageService screenManageService(
            ExtScreenMapper extScreenMapper,
            ExtScreenShareMapper extScreenShareMapper,
            ScreenSchemaValidator schemaValidator,
            ScreenMetricQueryService metricQueryService,
            SolidExtScreenProperties properties,
            ObjectProvider<SolidTenantProperties> tenantPropertiesProvider,
            ObjectProvider<List<ScreenLifecycleHook>> lifecycleHooksProvider,
            ObjectProvider<Clock> clockProvider
    ) {
        return new ScreenManageService(
                extScreenMapper,
                extScreenShareMapper,
                schemaValidator,
                metricQueryService,
                properties,
                tenantPropertiesProvider,
                lifecycleHooksProvider,
                clockProvider.getIfAvailable(Clock::systemDefaultZone)
        );
    }

    /**
     * 动态向 Sa-Token 放行公开免登录投屏端点与后台 WS 升级握手路径（不覆写内核白名单）。
     *
     * @return {@link SaTokenWhitelistProvider}
     */
    @Bean
    @ConditionalOnMissingBean(name = "extScreenSaTokenWhitelistProvider")
    public SaTokenWhitelistProvider extScreenSaTokenWhitelistProvider() {
        return () -> Set.of("/admin/ext/screen/ws", "/public/ext/screen/**");
    }

    /**
     * 注册受控分享访问凭证与口令防爆破状态存储。
     *
     * @param kvBackendProvider 可选 Redis 存储后端提供器
     * @param clockProvider     可选时钟提供器
     * @return {@link ScreenShareStateStore}
     */
    @Bean
    @ConditionalOnMissingBean
    public ScreenShareStateStore screenShareStateStore(
            ObjectProvider<ScreenShareStateStore.KvBackend> kvBackendProvider,
            ObjectProvider<Clock> clockProvider
    ) {
        return new ScreenShareStateStore(
                kvBackendProvider.getIfAvailable(),
                clockProvider.getIfAvailable(Clock::systemDefaultZone)
        );
    }

    /**
     * 注册活跃屏幕订阅群组跟踪器。
     *
     * @param kvBackendProvider 可选 Redis 存储后端提供器
     * @return {@link ScreenActiveGroupTracker}
     */
    @Bean
    @ConditionalOnMissingBean
    public ScreenActiveGroupTracker screenActiveGroupTracker(
            ObjectProvider<ScreenShareStateStore.KvBackend> kvBackendProvider
    ) {
        return new ScreenActiveGroupTracker(kvBackendProvider.getIfAvailable());
    }

    /**
     * 注册投屏分享治理与管理端 WS 短票据签发服务。
     *
     * @param extScreenMapper          大屏主表映射器
     * @param extScreenShareMapper     分享主表映射器
     * @param shareStateStore          分享状态存储
     * @param properties               大屏配置属性
     * @param tenantPropertiesProvider 多租户配置属性提供器
     * @param realtimeBridgeProvider   可选实时桥接提供器
     * @param clockProvider            可选时钟提供器
     * @return {@link ScreenShareManageService}
     */
    @Bean
    @ConditionalOnMissingBean
    public ScreenShareManageService screenShareManageService(
            ExtScreenMapper extScreenMapper,
            ExtScreenShareMapper extScreenShareMapper,
            ScreenShareStateStore shareStateStore,
            SolidExtScreenProperties properties,
            ObjectProvider<SolidTenantProperties> tenantPropertiesProvider,
            ObjectProvider<ScreenRealtimeBridge> realtimeBridgeProvider,
            ObjectProvider<Clock> clockProvider
    ) {
        return new ScreenShareManageService(
                extScreenMapper,
                extScreenShareMapper,
                shareStateStore,
                properties,
                tenantPropertiesProvider,
                realtimeBridgeProvider,
                clockProvider.getIfAvailable(Clock::systemDefaultZone)
        );
    }

    /**
     * 注册公开免登录投屏两步解锁、只读快照与断线换票服务。
     *
     * @param extScreenShareMapper      分享主表映射器
     * @param extScreenMapper           大屏主表映射器
     * @param schemaValidator           画布校验器
     * @param metricQueryService        指标查询服务
     * @param shareStateStore           分享状态存储
     * @param properties                大屏配置属性
     * @param remoteTenantServiceProvider 租户可用性检查服务提供器
     * @param realtimeBridgeProvider    可选实时桥接提供器
     * @param clockProvider             可选时钟提供器
     * @return {@link ScreenPublicService}
     */
    @Bean
    @ConditionalOnMissingBean
    public ScreenPublicService screenPublicService(
            ExtScreenShareMapper extScreenShareMapper,
            ExtScreenMapper extScreenMapper,
            ScreenSchemaValidator schemaValidator,
            ScreenMetricQueryService metricQueryService,
            ScreenShareStateStore shareStateStore,
            SolidExtScreenProperties properties,
            ObjectProvider<RemoteTenantService> remoteTenantServiceProvider,
            ObjectProvider<ScreenRealtimeBridge> realtimeBridgeProvider,
            ObjectProvider<Clock> clockProvider
    ) {
        return new ScreenPublicService(
                extScreenShareMapper,
                extScreenMapper,
                schemaValidator,
                metricQueryService,
                shareStateStore,
                properties,
                remoteTenantServiceProvider,
                realtimeBridgeProvider,
                clockProvider.getIfAvailable(Clock::systemDefaultZone)
        );
    }

    /**
     * 注册生产环境实时大屏分布式依赖 Fail-Fast 守卫。
     *
     * @param properties  大屏配置属性
     * @param environment Spring 环境
     * @param beanFactory 容器 Bean 工厂
     * @return {@link ExtScreenProdFailFastGuard}
     */
    @Bean
    @ConditionalOnMissingBean
    public ExtScreenProdFailFastGuard extScreenProdFailFastGuard(
            SolidExtScreenProperties properties,
            Environment environment,
            ListableBeanFactory beanFactory
    ) {
        return new ExtScreenProdFailFastGuard(properties, environment, beanFactory);
    }

    /**
     * 可选 Redis 状态存取后端装配配置（仅在引入 {@code StringRedisTemplate} 且容器存在 Bean 时激活）。
     */
    @Configuration(proxyBeanMethods = false)
    @ConditionalOnClass(name = "org.springframework.data.redis.core.StringRedisTemplate")
    @ConditionalOnProperty(prefix = "ateng.solid.ext.screen", name = "enabled", havingValue = "true")
    static class ScreenRedisBackendConfiguration {

        @Bean
        @ConditionalOnBean(StringRedisTemplate.class)
        @ConditionalOnMissingBean(ScreenShareStateStore.KvBackend.class)
        public ScreenShareStateStore.KvBackend screenRedisKvBackend(StringRedisTemplate redisTemplate) {
            return new RedisShareKvBackend(redisTemplate);
        }
    }

    /**
     * 可选 Redisson 采样槽短锁装配配置（仅在存在 {@code RedissonClient} Bean 时激活）。
     */
    @Configuration(proxyBeanMethods = false)
    @ConditionalOnClass(name = "org.redisson.api.RedissonClient")
    @ConditionalOnProperty(prefix = "ateng.solid.ext.screen", name = "enabled", havingValue = "true")
    static class ScreenRedissonLockConfiguration {

        @Bean
        @ConditionalOnBean(RedissonClient.class)
        @ConditionalOnMissingBean(ScreenClusterLockSupport.class)
        public ScreenClusterLockSupport redissonScreenClusterLockSupport(RedissonClient redissonClient) {
            return new ScreenClusterLockSupport.RedissonSlotLockSupport(redissonClient);
        }
    }

    /**
     * 可选实时通信协同装配配置（仅在引入 {@code ateng-boot-realtime} 时加载）。
     */
    @Configuration(proxyBeanMethods = false)
    @ConditionalOnClass(name = "io.github.atengk.boot.realtime.template.RealtimeTemplate")
    @ConditionalOnProperty(prefix = "ateng.solid.ext.screen", name = "enabled", havingValue = "true")
    static class ScreenRealtimeConfiguration {

        @Bean
        @ConditionalOnMissingBean
        public ScreenRealtimeCoordinator screenRealtimeCoordinator(
                ObjectProvider<RealtimeTemplate> realtimeTemplateProvider,
                ObjectProvider<RealtimeHandshakeTicketService> ticketServiceProvider,
                ExtScreenShareMapper extScreenShareMapper,
                ScreenShareStateStore shareStateStore,
                ScreenActiveGroupTracker activeGroupTracker,
                ObjectProvider<Clock> clockProvider
        ) {
            return new ScreenRealtimeCoordinator(
                    realtimeTemplateProvider,
                    ticketServiceProvider,
                    extScreenShareMapper,
                    shareStateStore,
                    activeGroupTracker,
                    clockProvider.getIfAvailable(Clock::systemDefaultZone)
            );
        }

        @Bean
        @ConditionalOnMissingBean
        public ScreenRealtimeGroupAuthProvider screenRealtimeGroupAuthProvider(
                ExtScreenMapper extScreenMapper,
                ExtScreenShareMapper extScreenShareMapper,
                ObjectProvider<RemoteTenantService> remoteTenantServiceProvider,
                ScreenActiveGroupTracker activeGroupTracker,
                ObjectProvider<Clock> clockProvider
        ) {
            return new ScreenRealtimeGroupAuthProvider(
                    extScreenMapper,
                    extScreenShareMapper,
                    remoteTenantServiceProvider,
                    activeGroupTracker,
                    clockProvider.getIfAvailable(Clock::systemDefaultZone)
            );
        }

        @Bean
        @ConditionalOnMissingBean
        public RealtimeScreenMetricPublisher realtimeScreenMetricPublisher(
                SolidExtScreenProperties properties,
                ObjectProvider<RealtimeTemplate> realtimeTemplateProvider,
                ScreenActiveGroupTracker activeGroupTracker,
                ExtScreenMapper extScreenMapper,
                ScreenSchemaValidator schemaValidator,
                ScreenMetricRegistry metricRegistry,
                ObjectProvider<Clock> clockProvider
        ) {
            return new RealtimeScreenMetricPublisher(
                    properties,
                    realtimeTemplateProvider,
                    activeGroupTracker,
                    extScreenMapper,
                    schemaValidator,
                    metricRegistry,
                    clockProvider.getIfAvailable(Clock::systemDefaultZone)
            );
        }
    }

    /**
     * 大屏 1 秒去重单点采样调度装配配置（仅在启用实时通道时激活定时调度）。
     */
    @Configuration(proxyBeanMethods = false)
    @EnableScheduling
    @ConditionalOnClass(name = "io.github.atengk.boot.realtime.template.RealtimeTemplate")
    @ConditionalOnProperty(prefix = "ateng.solid.ext.screen", name = {"enabled", "realtime-enabled"}, havingValue = "true")
    static class ScreenSamplingSchedulingConfiguration {

        @Bean
        @ConditionalOnMissingBean
        public ScreenMetricSamplingScheduler screenMetricSamplingScheduler(
                SolidExtScreenProperties properties,
                ObjectProvider<RealtimeTemplate> realtimeTemplateProvider,
                ObjectProvider<RealtimeGroupManager> groupManagerProvider,
                ScreenActiveGroupTracker activeGroupTracker,
                ExtScreenMapper extScreenMapper,
                ScreenSchemaValidator schemaValidator,
                ScreenMetricRegistry metricRegistry,
                ObjectProvider<ScreenClusterLockSupport> clusterLockSupportProvider,
                ObjectProvider<RemoteTenantService> remoteTenantServiceProvider,
                ObjectProvider<Clock> clockProvider
        ) {
            return new ScreenMetricSamplingScheduler(
                    properties,
                    realtimeTemplateProvider,
                    groupManagerProvider,
                    activeGroupTracker,
                    extScreenMapper,
                    schemaValidator,
                    metricRegistry,
                    clusterLockSupportProvider.getIfAvailable(ScreenClusterLockSupport.LocalNoopLockSupport::new),
                    remoteTenantServiceProvider,
                    clockProvider.getIfAvailable(Clock::systemDefaultZone)
            );
        }
    }
}
