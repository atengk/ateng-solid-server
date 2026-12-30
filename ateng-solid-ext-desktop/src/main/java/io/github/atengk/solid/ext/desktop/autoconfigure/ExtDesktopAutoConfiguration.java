package io.github.atengk.solid.ext.desktop.autoconfigure;

import io.github.atengk.boot.core.spi.TenantIgnoreTableProvider;
import io.github.atengk.boot.flyway.spi.FlywayModuleRegistration;
import io.github.atengk.boot.mybatisplus.properties.MybatisPlusProperties;
import io.github.atengk.solid.common.properties.SolidTenantProperties;
import io.github.atengk.solid.common.spi.extension.ExtensionFlywayConventions;
import io.github.atengk.solid.common.spi.extension.SolidExtensionDescriptor;
import io.github.atengk.solid.ext.desktop.controller.DesktopReleaseAdminController;
import io.github.atengk.solid.ext.desktop.controller.DesktopUpdatePublicController;
import io.github.atengk.solid.ext.desktop.guard.ExtDesktopProdFailFastGuard;
import io.github.atengk.solid.ext.desktop.mapper.ExtDesktopReleaseMapper;
import io.github.atengk.solid.ext.desktop.properties.SolidExtDesktopProperties;
import io.github.atengk.solid.ext.desktop.service.DesktopReleaseService;
import io.github.atengk.solid.ext.desktop.support.ExtDesktopPlatformAccessSupport;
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
import org.springframework.transaction.support.TransactionTemplate;

import java.util.Set;

/**
 * 跨平台桌面端发版与终端治理扩展自动装配：负责单开关零装配隔离、独立双库 Flyway {@code 280} 迁移、
 * 平台无租户版本表忽略登记、生产 Fail-Fast 安全守卫及版本发布/公开更新组件注册。
 *
 * @author Ateng
 * @since 2026-12-30
 */
@AutoConfiguration(afterName = "com.baomidou.mybatisplus.autoconfigure.MybatisPlusAutoConfiguration")
@EnableConfigurationProperties(SolidExtDesktopProperties.class)
public class ExtDesktopAutoConfiguration {

    /**
     * 扩展唯一标识
     */
    public static final String EXTENSION_ID = "desktop";

    /**
     * 桌面端扩展独立 Flyway 迁移模块执行顺序（顺位 280）
     */
    public static final int DESKTOP_FLYWAY_ORDER = ExtensionFlywayConventions.DEFAULT_MODULE_ORDER + 180;

    /**
     * 仅当 {@code ateng.solid.ext.desktop.enabled=true} 时装配数据持久层、平台发版服务、公开更新端点与安全守卫。
     */
    @Configuration(proxyBeanMethods = false)
    @ConditionalOnProperty(prefix = "ateng.solid.ext.desktop", name = "enabled", havingValue = "true")
    @MapperScan("io.github.atengk.solid.ext.desktop.mapper")
    @Import({
            DesktopReleaseAdminController.class,
            DesktopUpdatePublicController.class
    })
    static class EnabledDesktopConfiguration {

        /**
         * 注册桌面端扩展唯一能力描述符（非租户套餐门控，保障全部可用租户客户端透明更新与设备心跳）。
         *
         * @return {@link SolidExtensionDescriptor}
         */
        @Bean
        public SolidExtensionDescriptor extDesktopDescriptor() {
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
                    return false;
                }
            };
        }

        /**
         * 注册桌面端扩展独立双库 Flyway 迁移模块（顺位 280）。
         *
         * @return {@link FlywayModuleRegistration}
         */
        @Bean
        @ConditionalOnClass(FlywayModuleRegistration.class)
        public FlywayModuleRegistration extDesktopFlywayRegistration() {
            return FlywayModuleRegistration.builder(ExtensionFlywayConventions.moduleName(EXTENSION_ID))
                    .locations(ExtensionFlywayConventions.migrationLocation(EXTENSION_ID))
                    .table(ExtensionFlywayConventions.historyTableName(EXTENSION_ID))
                    .baselineOnMigrate(true)
                    .baselineVersion(ExtensionFlywayConventions.DEFAULT_BASELINE_VERSION)
                    .order(DESKTOP_FLYWAY_ORDER)
                    .build();
        }

        /**
         * 向持久化底座多租户过滤器贡献平台全局表忽略白名单（仅豁免 {@code ext_desktop_release}，
         * {@code ext_desktop_device} 严格保留行级租户隔离）。
         *
         * @return {@link TenantIgnoreTableProvider}
         */
        @Bean
        public TenantIgnoreTableProvider extDesktopTenantIgnoreTableProvider() {
            return () -> Set.of("ext_desktop_release");
        }

        /**
         * 注册生产环境启动期 Fail-Fast 安全守卫。
         *
         * @param properties                    桌面扩展强类型配置
         * @param environment                   Spring 环境对象
         * @param beanFactory                   Bean 工厂（校验 StringRedisTemplate 装配态）
         * @param mybatisPlusPropertiesProvider MyBatis-Plus 加密属性提供器
         * @return 生产安全守卫 Bean
         */
        @Bean
        @ConditionalOnMissingBean
        public ExtDesktopProdFailFastGuard extDesktopProdFailFastGuard(
                SolidExtDesktopProperties properties,
                Environment environment,
                ListableBeanFactory beanFactory,
                ObjectProvider<MybatisPlusProperties> mybatisPlusPropertiesProvider
        ) {
            return new ExtDesktopProdFailFastGuard(
                    properties, environment, beanFactory, mybatisPlusPropertiesProvider
            );
        }

        /**
         * 注册平台默认租户真实归属隔离守卫。
         *
         * @param tenantPropertiesProvider 全局多租户配置提供器
         * @return 平台隔离守卫组件
         */
        @Bean
        @ConditionalOnMissingBean
        public ExtDesktopPlatformAccessSupport extDesktopPlatformAccessSupport(
                ObjectProvider<SolidTenantProperties> tenantPropertiesProvider
        ) {
            return new ExtDesktopPlatformAccessSupport(tenantPropertiesProvider);
        }

        /**
         * 注册桌面版本发布治理与 Tauri 原生更新清单服务。
         *
         * @param releaseMapper         版本发布表持久层
         * @param properties            桌面扩展强类型配置
         * @param platformAccessSupport 平台隔离守卫
         * @param transactionTemplate   编程式事务模板
         * @return 桌面版本发布服务 Bean
         */
        @Bean
        @ConditionalOnMissingBean
        public DesktopReleaseService desktopReleaseService(
                ExtDesktopReleaseMapper releaseMapper,
                SolidExtDesktopProperties properties,
                ExtDesktopPlatformAccessSupport platformAccessSupport,
                TransactionTemplate transactionTemplate
        ) {
            return new DesktopReleaseService(releaseMapper, properties, platformAccessSupport, transactionTemplate);
        }
    }
}
