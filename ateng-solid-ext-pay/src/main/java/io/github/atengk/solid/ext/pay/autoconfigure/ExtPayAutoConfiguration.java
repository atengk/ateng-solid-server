package io.github.atengk.solid.ext.pay.autoconfigure;

import io.github.atengk.boot.flyway.spi.FlywayModuleRegistration;
import io.github.atengk.boot.mybatisplus.properties.MybatisPlusProperties;
import io.github.atengk.boot.pay.core.merchant.NamedMerchantRegistry;
import io.github.atengk.boot.pay.spi.PayMerchantConfigProvider;
import io.github.atengk.solid.common.properties.SolidTenantProperties;
import io.github.atengk.solid.common.spi.extension.ExtensionFlywayConventions;
import io.github.atengk.solid.common.spi.extension.SolidExtensionDescriptor;
import io.github.atengk.solid.ext.pay.controller.PayMerchantController;
import io.github.atengk.solid.ext.pay.guard.ExtPayProdFailFastGuard;
import io.github.atengk.solid.ext.pay.mapper.ExtPayMerchantMapper;
import io.github.atengk.solid.ext.pay.mapper.ExtPayOrderMapper;
import io.github.atengk.solid.ext.pay.mapper.ExtPayRefundMapper;
import io.github.atengk.solid.ext.pay.properties.SolidExtPayProperties;
import io.github.atengk.solid.ext.pay.provider.ExtPayMerchantConfigProvider;
import io.github.atengk.solid.ext.pay.service.PayMerchantService;
import io.github.atengk.solid.ext.pay.support.ExtPayMerchantCacheCoordinator;
import io.github.atengk.solid.ext.pay.support.ExtPayMerchantEvictRegistrar;
import io.github.atengk.solid.ext.pay.support.PayMerchantCodec;
import io.github.atengk.solid.ext.pay.support.PayMerchantConfigValidator;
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
 * {@code ext-pay} 统一商业支付中心扩展自动装配入口。
 * <p>
 * 仅在 {@code ateng.solid.ext.pay.enabled=true} 时激活，先于 {@code AtengPayAutoConfiguration} 与
 * {@code PayCommonAutoConfiguration} 完成动态商户配置供给器、独立双库迁移、生产四项 Fail-Fast 守卫与商户管理闭环注册。
 * </p>
 *
 * @author Ateng
 * @since 2026-12-17
 */
@AutoConfiguration(
        beforeName = {
                "io.github.atengk.solid.common.autoconfigure.PayCommonAutoConfiguration",
                "io.github.atengk.boot.pay.autoconfigure.AtengPayAutoConfiguration"
        },
        afterName = "com.baomidou.mybatisplus.autoconfigure.MybatisPlusAutoConfiguration"
)
@ConditionalOnProperty(prefix = "ateng.solid.ext.pay", name = "enabled", havingValue = "true")
@EnableConfigurationProperties(SolidExtPayProperties.class)
@MapperScan("io.github.atengk.solid.ext.pay.mapper")
@Import(PayMerchantController.class)
public class ExtPayAutoConfiguration {

    /**
     * 扩展唯一标识
     */
    public static final String EXTENSION_ID = "pay";

    /**
     * 支付扩展独立 Flyway 迁移顺位（250）
     */
    public static final int PAY_FLYWAY_ORDER = ExtensionFlywayConventions.DEFAULT_MODULE_ORDER + 150;

    /**
     * 注册支付中心双库独立 Flyway 迁移模块。
     *
     * @return {@link FlywayModuleRegistration}
     */
    @Bean
    @ConditionalOnClass(FlywayModuleRegistration.class)
    public FlywayModuleRegistration extPayFlywayRegistration() {
        return FlywayModuleRegistration.builder(ExtensionFlywayConventions.moduleName(EXTENSION_ID))
                .locations(ExtensionFlywayConventions.migrationLocation(EXTENSION_ID))
                .table(ExtensionFlywayConventions.historyTableName(EXTENSION_ID))
                .baselineOnMigrate(true)
                .baselineVersion(ExtensionFlywayConventions.DEFAULT_BASELINE_VERSION)
                .order(PAY_FLYWAY_ORDER)
                .build();
    }

    /**
     * 注册支付中心扩展描述符（登录前零暴露、双形态前端可见并受租户套餐门控）。
     *
     * @return {@link SolidExtensionDescriptor}
     */
    @Bean
    @ConditionalOnMissingBean(name = "extPayDescriptor")
    public SolidExtensionDescriptor extPayDescriptor() {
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
    public PayMerchantConfigValidator payMerchantConfigValidator(
            SolidExtPayProperties properties,
            Environment environment
    ) {
        return new PayMerchantConfigValidator(properties, environment);
    }

    @Bean
    @ConditionalOnMissingBean
    public PayMerchantCodec payMerchantCodec(SolidExtPayProperties properties) {
        return new PayMerchantCodec(properties);
    }

    @Bean
    @ConditionalOnMissingBean
    public ExtPayMerchantCacheCoordinator extPayMerchantCacheCoordinator(
            ObjectProvider<NamedMerchantRegistry> merchantRegistryProvider,
            ObjectProvider<StringRedisTemplate> redisTemplateProvider
    ) {
        return new ExtPayMerchantCacheCoordinator(merchantRegistryProvider, redisTemplateProvider);
    }

    @Bean
    @ConditionalOnMissingBean(name = "extPayMerchantConfigProvider")
    public PayMerchantConfigProvider extPayMerchantConfigProvider(
            ExtPayMerchantMapper merchantMapper,
            PayMerchantCodec merchantCodec
    ) {
        return new ExtPayMerchantConfigProvider(merchantMapper, merchantCodec);
    }

    @Bean
    @ConditionalOnMissingBean
    public PayMerchantService payMerchantService(
            ExtPayMerchantMapper merchantMapper,
            ExtPayOrderMapper orderMapper,
            ExtPayRefundMapper refundMapper,
            PayMerchantConfigValidator configValidator,
            PayMerchantCodec merchantCodec,
            ExtPayMerchantCacheCoordinator cacheCoordinator,
            SolidExtPayProperties properties,
            Environment environment,
            ObjectProvider<SolidTenantProperties> tenantPropertiesProvider
    ) {
        return new PayMerchantService(
                merchantMapper,
                orderMapper,
                refundMapper,
                configValidator,
                merchantCodec,
                cacheCoordinator,
                properties,
                environment,
                tenantPropertiesProvider
        );
    }

    @Bean
    @ConditionalOnMissingBean
    public ExtPayProdFailFastGuard extPayProdFailFastGuard(
            SolidExtPayProperties properties,
            Environment environment,
            ListableBeanFactory beanFactory,
            ObjectProvider<MybatisPlusProperties> mybatisPlusPropertiesProvider
    ) {
        return new ExtPayProdFailFastGuard(properties, environment, beanFactory, mybatisPlusPropertiesProvider);
    }

    /**
     * 可选 Redis Pub/Sub 商户热驱逐订阅挂接配置（仅当类路径存在 Redis 监听容器时装配）。
     */
    @Configuration(proxyBeanMethods = false)
    @ConditionalOnClass(name = "org.springframework.data.redis.listener.RedisMessageListenerContainer")
    @ConditionalOnProperty(prefix = "ateng.solid.ext.pay", name = "enabled", havingValue = "true")
    static class RedisMerchantEvictListenerConfiguration {

        @Bean
        @ConditionalOnMissingBean
        public ExtPayMerchantEvictRegistrar extPayMerchantEvictRegistrar(
                ObjectProvider<RedisMessageListenerContainer> containerProvider,
                ExtPayMerchantCacheCoordinator cacheCoordinator
        ) {
            return new ExtPayMerchantEvictRegistrar(containerProvider, cacheCoordinator);
        }
    }
}
