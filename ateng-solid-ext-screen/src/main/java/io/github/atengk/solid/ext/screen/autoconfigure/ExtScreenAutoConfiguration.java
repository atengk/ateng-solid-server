package io.github.atengk.solid.ext.screen.autoconfigure;

import io.github.atengk.boot.flyway.spi.FlywayModuleRegistration;
import io.github.atengk.solid.common.properties.SolidTenantProperties;
import io.github.atengk.solid.common.spi.extension.ExtensionFlywayConventions;
import io.github.atengk.solid.common.spi.extension.SolidExtensionDescriptor;
import io.github.atengk.solid.common.spi.screen.SolidMetricDataProvider;
import io.github.atengk.solid.ext.screen.controller.ScreenAdminController;
import io.github.atengk.solid.ext.screen.mapper.ExtScreenMapper;
import io.github.atengk.solid.ext.screen.mapper.ExtScreenShareMapper;
import io.github.atengk.solid.ext.screen.metric.DemoScreenMetricDataProvider;
import io.github.atengk.solid.ext.screen.properties.SolidExtScreenProperties;
import io.github.atengk.solid.ext.screen.service.ScreenManageService;
import io.github.atengk.solid.ext.screen.service.ScreenMetricQueryService;
import io.github.atengk.solid.ext.screen.support.ScreenLifecycleHook;
import io.github.atengk.solid.ext.screen.support.ScreenMetricRegistry;
import io.github.atengk.solid.ext.screen.support.ScreenSchemaValidator;
import org.mybatis.spring.annotation.MapperScan;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnClass;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;

import java.time.Clock;
import java.util.List;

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
        afterName = "com.baomidou.mybatisplus.autoconfigure.MybatisPlusAutoConfiguration"
)
@ConditionalOnProperty(prefix = "ateng.solid.ext.screen", name = "enabled", havingValue = "true")
@EnableConfigurationProperties(SolidExtScreenProperties.class)
@MapperScan("io.github.atengk.solid.ext.screen.mapper")
@Import({
        ScreenAdminController.class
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
}
