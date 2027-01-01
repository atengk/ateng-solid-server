package io.github.atengk.solid.ext.job.autoconfigure;

import io.github.atengk.boot.flyway.spi.FlywayModuleRegistration;
import io.github.atengk.boot.satoken.spi.SaTokenWhitelistProvider;
import io.github.atengk.job.admin.security.AtengJobAuthProvider;
import io.github.atengk.job.admin.security.TenantScopeResolver;
import io.github.atengk.job.worker.spring.autoconfigure.AtengJobWorkerProperties;
import io.github.atengk.solid.common.properties.SolidTenantProperties;
import io.github.atengk.solid.common.spi.extension.ExtensionFlywayConventions;
import io.github.atengk.solid.common.spi.extension.SolidExtensionDescriptor;
import io.github.atengk.solid.ext.job.controller.ExtJobConsoleProxyController;
import io.github.atengk.solid.ext.job.controller.ExtJobEmbeddedSecurityBridge;
import io.github.atengk.solid.ext.job.controller.ExtJobMetaController;
import io.github.atengk.solid.ext.job.guard.ExtJobProdFailFastGuard;
import io.github.atengk.solid.ext.job.handler.SolidJobDemoEchoHandler;
import io.github.atengk.solid.ext.job.handler.SolidJobDemoShardingHandler;
import io.github.atengk.solid.ext.job.handler.SolidJobDemoShowcaseHandlers;
import io.github.atengk.solid.ext.job.properties.SolidExtJobProperties;
import io.github.atengk.solid.ext.job.service.ExtJobConsoleProxyService;
import io.github.atengk.solid.ext.job.support.ExtJobAccessResolver;
import io.github.atengk.solid.system.api.service.RemoteExtensionService;
import io.github.atengk.solid.system.api.service.RemoteTenantService;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.AllNestedConditions;
import org.springframework.boot.autoconfigure.condition.ConditionalOnClass;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Conditional;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Import;
import org.springframework.core.env.Environment;

/**
 * 分布式任务调度扩展（{@code ext-job}）双模式自动装配配置。
 * <p>
 * 位于上游嵌入式引擎与远程 Worker 自动装配之后、上游控制面 Web 自动装配之前执行，确保：
 * 1. 关闭态零 Bean 装配（受 {@code ateng.solid.ext.job.enabled=true} 单开关门控）；
 * 2. 内嵌模式（{@code mode=embedded}，默认）优先注册宿主 Sa-Token {@link AtengJobAuthProvider}、多租户
 *    {@link TenantScopeResolver} 与 6 项只读控制台静态资产 {@link SaTokenWhitelistProvider}，零反向代理直挂同源控制面；
 * 3. 外接模式（{@code mode=remote}）激活纯 JDK 21 HttpClient 同源受权控制台 BFF 反向代理与零库远程执行器。
 * </p>
 *
 * @author Ateng
 * @since 2027-01-01
 */
@AutoConfiguration(
        afterName = {
                "io.github.atengk.job.spring.autoconfigure.AtengJobAutoConfiguration",
                "io.github.atengk.job.spring.autoconfigure.AtengJobConsoleAutoConfiguration",
                "io.github.atengk.job.worker.spring.autoconfigure.AtengJobWorkerAutoConfiguration"
        },
        beforeName = "io.github.atengk.job.spring.autoconfigure.AtengJobAdminWebAutoConfiguration"
)
@EnableConfigurationProperties(SolidExtJobProperties.class)
public class ExtJobAutoConfiguration {

    /**
     * 扩展唯一标识（与菜单路径 {@code /ext/job} 及脱壳清单对齐）
     */
    public static final String EXTENSION_ID = "job";

    /**
     * 分布式任务调度扩展独立 Flyway 迁移模块执行顺序（顺位 310，排在 ext-portal 300 之后）
     */
    public static final int JOB_FLYWAY_ORDER = ExtensionFlywayConventions.DEFAULT_MODULE_ORDER + 210;

    /**
     * 仅当唯一主开关 {@code ateng.solid.ext.job.enabled=true} 时激活扩展公共 Bean 与对应模式子配置。
     */
    @Configuration(proxyBeanMethods = false)
    @ConditionalOnProperty(prefix = "ateng.solid.ext.job", name = "enabled", havingValue = "true")
    @Import(ExtJobMetaController.class)
    static class EnabledExtJobConfiguration {

        /**
         * 注册分布式任务调度扩展能力描述符（受租户套餐门控 {@code isTenantPackageGated = true}）。
         *
         * @return {@link SolidExtensionDescriptor}
         */
        @Bean
        public SolidExtensionDescriptor extJobDescriptor() {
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
         * 注册独立双库 Flyway 迁移模块（顺位 310，仅幂等写入 {@code sys_menu} 种子 71000 ~ 71006）。
         *
         * @return {@link FlywayModuleRegistration}
         */
        @Bean
        @ConditionalOnClass(FlywayModuleRegistration.class)
        public FlywayModuleRegistration extJobFlywayRegistration() {
            return FlywayModuleRegistration.builder(ExtensionFlywayConventions.moduleName(EXTENSION_ID))
                    .locations(ExtensionFlywayConventions.migrationLocation(EXTENSION_ID))
                    .table(ExtensionFlywayConventions.historyTableName(EXTENSION_ID))
                    .baselineOnMigrate(true)
                    .baselineVersion(ExtensionFlywayConventions.DEFAULT_BASELINE_VERSION)
                    .order(JOB_FLYWAY_ORDER)
                    .build();
        }

        /**
         * 注册生产环境启动期 Fail-Fast 安全守卫（双模式差异化校验）。
         */
        @Bean
        @ConditionalOnMissingBean
        public ExtJobProdFailFastGuard extJobProdFailFastGuard(
                SolidExtJobProperties properties,
                Environment environment,
                ObjectProvider<AtengJobWorkerProperties> workerPropertiesProvider
        ) {
            return new ExtJobProdFailFastGuard(properties, environment, workerPropertiesProvider);
        }

        /**
         * 注册多租户二维隔离、租户套餐门控与六项权限原子映射解析器。
         */
        @Bean
        @ConditionalOnMissingBean
        public ExtJobAccessResolver extJobAccessResolver(
                SolidExtJobProperties properties,
                ObjectProvider<SolidTenantProperties> tenantPropertiesProvider,
                ObjectProvider<RemoteTenantService> remoteTenantServiceProvider,
                ObjectProvider<RemoteExtensionService> remoteExtensionServiceProvider
        ) {
            return new ExtJobAccessResolver(
                    properties,
                    tenantPropertiesProvider,
                    remoteTenantServiceProvider,
                    remoteExtensionServiceProvider
            );
        }

        /**
         * 内嵌模式（默认）：将上游控制面鉴权与多租户解析委派给宿主 Sa-Token + {@link ExtJobAccessResolver}，
         * 并通过官方 {@link SaTokenWhitelistProvider} SPI 仅放行 6 项只读控制台静态资产。
         * <p>
         * 使用自洽组合条件显式同时校验 {@code enabled=true} 与 {@code mode=embedded}，防止宿主
         * {@code @ComponentScan("io.github.atengk.solid")} 在扩展关闭态独立扫入静态嵌套配置导致依赖缺失。
         * </p>
         */
        @Configuration(proxyBeanMethods = false)
        @Conditional(EmbeddedModeEnabledCondition.class)
        static class EmbeddedModeConfiguration {

            @Bean
            @ConditionalOnMissingBean(AtengJobAuthProvider.class)
            public AtengJobAuthProvider extJobEmbeddedAuthProvider(
                    ExtJobAccessResolver accessResolver,
                    SolidExtJobProperties properties
            ) {
                return new ExtJobEmbeddedSecurityBridge.SolidAtengJobAuthProvider(accessResolver, properties);
            }

            @Bean
            @ConditionalOnMissingBean(TenantScopeResolver.class)
            @ConditionalOnProperty(prefix = "ateng.solid.tenant", name = "enabled", havingValue = "true")
            public TenantScopeResolver extJobEmbeddedTenantScopeResolver(
                    ExtJobAccessResolver accessResolver,
                    SolidExtJobProperties properties
            ) {
                return new ExtJobEmbeddedSecurityBridge.SolidTenantScopeResolver(accessResolver, properties);
            }

            @Bean
            @ConditionalOnClass(SaTokenWhitelistProvider.class)
            public SaTokenWhitelistProvider extJobEmbeddedConsoleStaticWhitelistProvider() {
                return () -> ExtJobEmbeddedSecurityBridge.EMBEDDED_STATIC_WHITELIST_PATHS;
            }
        }

        /**
         * 外接独立服务端模式：激活纯 JDK 21 HttpClient 同源受权控制台 BFF 反向代理（与内嵌控制面控制器互斥）。
         */
        @Configuration(proxyBeanMethods = false)
        @Conditional(RemoteModeEnabledCondition.class)
        @Import(ExtJobConsoleProxyController.class)
        static class RemoteModeConfiguration {

            @Bean
            @ConditionalOnMissingBean
            public ExtJobConsoleProxyService extJobConsoleProxyService(
                    SolidExtJobProperties properties,
                    ExtJobAccessResolver accessResolver
            ) {
                return new ExtJobConsoleProxyService(properties, accessResolver);
            }
        }

        /**
         * 仅非生产且显式开启 {@code demo-handlers-enabled=true} 时注册零副作用回显与动态切片示范处理器。
         */
        @Configuration(proxyBeanMethods = false)
        @Conditional(DemoHandlersEnabledCondition.class)
        static class DemoHandlersConfiguration {

            @Bean
            @ConditionalOnMissingBean
            public SolidJobDemoEchoHandler solidJobDemoEchoHandler() {
                return new SolidJobDemoEchoHandler();
            }

            @Bean
            @ConditionalOnMissingBean
            public SolidJobDemoShardingHandler solidJobDemoShardingHandler(Environment environment) {
                String defaultTenant = Boolean.TRUE.equals(environment.getProperty("ateng.solid.tenant.enabled", Boolean.class))
                        ? "0"
                        : "default";
                String demoTenantId = environment.getProperty("ateng.solid.ext.job.demo-tenant-id", defaultTenant);
                return new SolidJobDemoShardingHandler(demoTenantId);
            }

            @Bean
            @ConditionalOnMissingBean
            public SolidJobDemoShowcaseHandlers solidJobDemoShowcaseHandlers() {
                return new SolidJobDemoShowcaseHandlers();
            }
        }
    }

    /**
     * 组合条件：扩展开启且处于 {@code embedded}（缺省默认）模式。
     */
    static final class EmbeddedModeEnabledCondition extends AllNestedConditions {

        EmbeddedModeEnabledCondition() {
            super(ConfigurationPhase.PARSE_CONFIGURATION);
        }

        @ConditionalOnProperty(prefix = "ateng.solid.ext.job", name = "enabled", havingValue = "true")
        static class OnEnabled {
        }

        @ConditionalOnProperty(prefix = "ateng.solid.ext.job", name = "mode", havingValue = "embedded", matchIfMissing = true)
        static class OnEmbeddedMode {
        }
    }

    /**
     * 组合条件：扩展开启且处于 {@code remote} 模式。
     */
    static final class RemoteModeEnabledCondition extends AllNestedConditions {

        RemoteModeEnabledCondition() {
            super(ConfigurationPhase.PARSE_CONFIGURATION);
        }

        @ConditionalOnProperty(prefix = "ateng.solid.ext.job", name = "enabled", havingValue = "true")
        static class OnEnabled {
        }

        @ConditionalOnProperty(prefix = "ateng.solid.ext.job", name = "mode", havingValue = "remote")
        static class OnRemoteMode {
        }
    }

    /**
     * 组合条件：扩展开启且显式开启内置示范处理器。
     */
    static final class DemoHandlersEnabledCondition extends AllNestedConditions {

        DemoHandlersEnabledCondition() {
            super(ConfigurationPhase.PARSE_CONFIGURATION);
        }

        @ConditionalOnProperty(prefix = "ateng.solid.ext.job", name = "enabled", havingValue = "true")
        static class OnEnabled {
        }

        @ConditionalOnProperty(prefix = "ateng.solid.ext.job", name = "demo-handlers-enabled", havingValue = "true")
        static class OnDemoHandlersEnabled {
        }
    }
}
