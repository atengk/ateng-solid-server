package io.github.atengk.solid.ext.mall.autoconfigure;

import io.github.atengk.boot.flyway.spi.FlywayModuleRegistration;
import io.github.atengk.boot.mybatisplus.properties.MybatisPlusProperties;
import io.github.atengk.solid.common.spi.extension.ExtensionFlywayConventions;
import io.github.atengk.solid.common.spi.extension.SolidExtensionDescriptor;
import io.github.atengk.solid.ext.mall.guard.ExtMallStartupAndProdGuard;
import io.github.atengk.solid.ext.mall.properties.SolidExtMallProperties;
import io.github.atengk.solid.ext.member.api.service.RemoteMemberService;
import org.mybatis.spring.annotation.MapperScan;
import org.springframework.beans.factory.ListableBeanFactory;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnClass;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.core.env.Environment;

/**
 * 精简示范精品商城（{@code ext-mall}）核心自动装配入口。
 * <p>
 * 仅在 {@code ateng.solid.ext.mall.enabled=true} 时激活，注册双库 Flyway {@code ext_mall}（顺位 {@code 270}）、
 * 唯一扩展描述符（{@code id = "mall"}、{@code isTenantPackageGated = true}）及启动期依赖与生产熔断守卫。
 * </p>
 *
 * @author Ateng
 * @since 2026-12-25
 */
@AutoConfiguration(
        afterName = {
                "org.springframework.boot.autoconfigure.data.redis.RedisAutoConfiguration",
                "com.baomidou.mybatisplus.autoconfigure.MybatisPlusAutoConfiguration",
                "io.github.atengk.solid.ext.member.storage.autoconfigure.ExtMemberStorageAutoConfiguration"
        }
)
@ConditionalOnProperty(prefix = "ateng.solid.ext.mall", name = "enabled", havingValue = "true")
@EnableConfigurationProperties(SolidExtMallProperties.class)
@MapperScan("io.github.atengk.solid.ext.mall.mapper")
public class ExtMallAutoConfiguration {

    /**
     * 扩展唯一标识
     */
    public static final String EXTENSION_ID = "mall";

    /**
     * 商城扩展独立 Flyway 迁移执行顺位（270）
     */
    public static final int MALL_FLYWAY_ORDER = ExtensionFlywayConventions.DEFAULT_MODULE_ORDER + 170;

    /**
     * 注册双库独立 Flyway 迁移模块。
     *
     * @return {@link FlywayModuleRegistration}
     */
    @Bean
    @ConditionalOnClass(FlywayModuleRegistration.class)
    public FlywayModuleRegistration extMallFlywayRegistration() {
        return FlywayModuleRegistration.builder(ExtensionFlywayConventions.moduleName(EXTENSION_ID))
                .locations(ExtensionFlywayConventions.migrationLocation(EXTENSION_ID))
                .table(ExtensionFlywayConventions.historyTableName(EXTENSION_ID))
                .baselineOnMigrate(true)
                .baselineVersion(ExtensionFlywayConventions.DEFAULT_BASELINE_VERSION)
                .order(MALL_FLYWAY_ORDER)
                .build();
    }

    /**
     * 唯一注册 {@code ext-mall} 扩展描述符（登录前不暴露至后台登录页、双形态前端可见、受租户套餐门控）。
     *
     * @return {@link SolidExtensionDescriptor}
     */
    @Bean
    @ConditionalOnMissingBean(name = "extMallDescriptor")
    public SolidExtensionDescriptor extMallDescriptor() {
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
     * 注册启动期前置扩展与生产安全红线 Fail-Fast 守卫。
     *
     * @param properties                   商城强类型配置
     * @param environment                  Spring 环境
     * @param beanFactory                  Bean 工厂
     * @param remoteMemberServiceProvider  前置会员远程契约提供器
     * @param extensionDescriptorsProvider 扩展描述符集合提供器
     * @param mybatisPlusPropertiesProvider 字段加密属性提供器
     * @return {@link ExtMallStartupAndProdGuard}
     */
    @Bean
    @ConditionalOnMissingBean
    public ExtMallStartupAndProdGuard extMallStartupAndProdGuard(
            SolidExtMallProperties properties,
            Environment environment,
            ListableBeanFactory beanFactory,
            ObjectProvider<RemoteMemberService> remoteMemberServiceProvider,
            ObjectProvider<SolidExtensionDescriptor> extensionDescriptorsProvider,
            ObjectProvider<MybatisPlusProperties> mybatisPlusPropertiesProvider
    ) {
        return new ExtMallStartupAndProdGuard(
                properties,
                environment,
                beanFactory,
                remoteMemberServiceProvider,
                extensionDescriptorsProvider,
                mybatisPlusPropertiesProvider
        );
    }
}
