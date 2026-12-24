package io.github.atengk.solid.ext.pay.autoconfigure;

import io.github.atengk.boot.flyway.spi.FlywayModuleRegistration;
import io.github.atengk.boot.mybatisplus.properties.MybatisPlusProperties;
import io.github.atengk.boot.pay.core.PayTemplate;
import io.github.atengk.boot.pay.core.bill.PayBillParser;
import io.github.atengk.boot.pay.core.callback.PayCallbackHandler;
import io.github.atengk.boot.pay.core.lock.PayLockManager;
import io.github.atengk.boot.pay.core.merchant.NamedMerchantRegistry;
import io.github.atengk.boot.pay.spi.PayCallbackListener;
import io.github.atengk.boot.pay.spi.PayMerchantConfigProvider;
import io.github.atengk.solid.common.event.DomainEventPublisher;
import io.github.atengk.solid.common.properties.SolidTenantProperties;
import io.github.atengk.solid.common.spi.extension.ExtensionFlywayConventions;
import io.github.atengk.solid.common.spi.extension.SolidExtensionDescriptor;
import io.github.atengk.solid.common.spi.open.OpenWebhookEventDescriptor;
import io.github.atengk.solid.common.spi.open.OpenWebhookEventPublisher;
import io.github.atengk.solid.common.spi.pay.PayGatewayService;
import io.github.atengk.solid.ext.pay.controller.PayMerchantController;
import io.github.atengk.solid.ext.pay.controller.PayNotifyLogController;
import io.github.atengk.solid.ext.pay.controller.PayOrderController;
import io.github.atengk.solid.ext.pay.controller.PayPublicNotifyController;
import io.github.atengk.solid.ext.pay.controller.PayReconcileController;
import io.github.atengk.solid.ext.pay.controller.PayRefundController;
import io.github.atengk.solid.ext.pay.controller.PaySandboxController;
import io.github.atengk.solid.ext.pay.guard.ExtPayProdFailFastGuard;
import io.github.atengk.solid.ext.pay.listener.ExtPayCallbackListener;
import io.github.atengk.solid.ext.pay.mapper.ExtPayMerchantMapper;
import io.github.atengk.solid.ext.pay.mapper.ExtPayNotifyLogMapper;
import io.github.atengk.solid.ext.pay.mapper.ExtPayOrderMapper;
import io.github.atengk.solid.ext.pay.mapper.ExtPayReconcileBatchMapper;
import io.github.atengk.solid.ext.pay.mapper.ExtPayReconcileDiffMapper;
import io.github.atengk.solid.ext.pay.mapper.ExtPayRefundMapper;
import io.github.atengk.solid.ext.pay.properties.SolidExtPayProperties;
import io.github.atengk.solid.ext.pay.provider.ExtPayMerchantConfigProvider;
import io.github.atengk.solid.ext.pay.scheduler.PayNotifyLogCleanupScheduler;
import io.github.atengk.solid.ext.pay.scheduler.PayOrderExpireScanScheduler;
import io.github.atengk.solid.ext.pay.scheduler.PayReconcileScheduler;
import io.github.atengk.solid.ext.pay.scheduler.PaySchedulerLock;
import io.github.atengk.solid.ext.pay.service.PayGatewayServiceImpl;
import io.github.atengk.solid.ext.pay.service.PayMerchantService;
import io.github.atengk.solid.ext.pay.service.PayNotifyService;
import io.github.atengk.solid.ext.pay.service.PayReconcileService;
import io.github.atengk.solid.ext.pay.service.PaySandboxService;
import io.github.atengk.solid.ext.pay.service.PayTradeAdminService;
import io.github.atengk.solid.ext.pay.service.PayTradeSettlementService;
import io.github.atengk.solid.ext.pay.support.ExtPayMerchantCacheCoordinator;
import io.github.atengk.solid.ext.pay.support.ExtPayMerchantEvictRegistrar;
import io.github.atengk.solid.ext.pay.support.ExtPayWebhookEventDescriptor;
import io.github.atengk.solid.ext.pay.support.MockPayBillGenerator;
import io.github.atengk.solid.ext.pay.support.MockPayChannelExecutor;
import io.github.atengk.solid.ext.pay.support.PayLockSupport;
import io.github.atengk.solid.ext.pay.support.PayMerchantCodec;
import io.github.atengk.solid.ext.pay.support.PayMerchantConfigValidator;
import io.github.atengk.solid.system.api.service.RemoteTenantService;
import org.mybatis.spring.annotation.MapperScan;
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
import org.springframework.transaction.PlatformTransactionManager;

import java.time.Clock;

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
@Import({
        PayMerchantController.class,
        PayOrderController.class,
        PayRefundController.class,
        PayNotifyLogController.class,
        PayReconcileController.class,
        PaySandboxController.class,
        PayPublicNotifyController.class
})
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
    public PayLockSupport payLockSupport(ObjectProvider<PayLockManager> payLockManagerProvider) {
        return new PayLockSupport(payLockManagerProvider);
    }

    @Bean
    @ConditionalOnMissingBean
    public MockPayChannelExecutor mockPayChannelExecutor(ObjectProvider<Clock> clockProvider) {
        return new MockPayChannelExecutor(clockProvider.getIfAvailable(Clock::systemDefaultZone));
    }

    @Bean
    @ConditionalOnMissingBean(name = "extPayWebhookEventDescriptor")
    public OpenWebhookEventDescriptor extPayWebhookEventDescriptor() {
        return new ExtPayWebhookEventDescriptor();
    }

    @Bean
    @ConditionalOnMissingBean
    public PayTradeSettlementService payTradeSettlementService(
            ExtPayOrderMapper orderMapper,
            ExtPayRefundMapper refundMapper,
            ObjectProvider<DomainEventPublisher> domainEventPublisherProvider,
            ObjectProvider<OpenWebhookEventPublisher> webhookEventPublisherProvider,
            ObjectProvider<Clock> clockProvider
    ) {
        return new PayTradeSettlementService(
                orderMapper,
                refundMapper,
                domainEventPublisherProvider,
                webhookEventPublisherProvider,
                clockProvider.getIfAvailable(Clock::systemDefaultZone)
        );
    }

    @Bean
    @ConditionalOnMissingBean(name = "extPayCallbackListener")
    public PayCallbackListener extPayCallbackListener(
            PayTradeSettlementService settlementService,
            ObjectProvider<Clock> clockProvider
    ) {
        return new ExtPayCallbackListener(
                settlementService,
                clockProvider.getIfAvailable(Clock::systemDefaultZone)
        );
    }

    @Bean
    @ConditionalOnMissingBean(PayGatewayService.class)
    public PayGatewayServiceImpl payGatewayService(
            ExtPayMerchantMapper merchantMapper,
            ExtPayOrderMapper orderMapper,
            ExtPayRefundMapper refundMapper,
            PayMerchantCodec merchantCodec,
            MockPayChannelExecutor mockExecutor,
            PayTradeSettlementService settlementService,
            PayLockSupport lockSupport,
            SolidExtPayProperties properties,
            Environment environment,
            PlatformTransactionManager transactionManager,
            ObjectProvider<PayTemplate> payTemplateProvider,
            ObjectProvider<SolidTenantProperties> tenantPropertiesProvider,
            ObjectProvider<PayNotifyService> payNotifyServiceProvider,
            ObjectProvider<Clock> clockProvider
    ) {
        return new PayGatewayServiceImpl(
                merchantMapper,
                orderMapper,
                refundMapper,
                merchantCodec,
                mockExecutor,
                settlementService,
                lockSupport,
                properties,
                environment,
                transactionManager,
                payTemplateProvider,
                tenantPropertiesProvider,
                payNotifyServiceProvider,
                clockProvider.getIfAvailable(Clock::systemDefaultZone)
        );
    }

    @Bean
    @ConditionalOnMissingBean
    public PayNotifyService payNotifyService(
            ExtPayMerchantMapper merchantMapper,
            ExtPayNotifyLogMapper notifyLogMapper,
            PayMerchantCodec merchantCodec,
            MockPayChannelExecutor mockExecutor,
            PayTradeSettlementService settlementService,
            ExtPayMerchantCacheCoordinator cacheCoordinator,
            SolidExtPayProperties properties,
            Environment environment,
            ObjectProvider<PayCallbackHandler> callbackHandlerProvider,
            ObjectProvider<RemoteTenantService> remoteTenantServiceProvider,
            ObjectProvider<SolidTenantProperties> tenantPropertiesProvider,
            ObjectProvider<Clock> clockProvider
    ) {
        return new PayNotifyService(
                merchantMapper,
                notifyLogMapper,
                merchantCodec,
                mockExecutor,
                settlementService,
                cacheCoordinator,
                properties,
                environment,
                callbackHandlerProvider,
                remoteTenantServiceProvider,
                tenantPropertiesProvider,
                clockProvider.getIfAvailable(Clock::systemDefaultZone)
        );
    }

    @Bean
    @ConditionalOnMissingBean
    public PayTradeAdminService payTradeAdminService(
            ExtPayOrderMapper orderMapper,
            ExtPayRefundMapper refundMapper,
            PayGatewayServiceImpl payGatewayService,
            ObjectProvider<SolidTenantProperties> tenantPropertiesProvider
    ) {
        return new PayTradeAdminService(orderMapper, refundMapper, payGatewayService, tenantPropertiesProvider);
    }

    @Bean
    @ConditionalOnMissingBean
    public PayBillParser payBillParser() {
        return new PayBillParser();
    }

    @Bean
    @ConditionalOnMissingBean
    public MockPayBillGenerator mockPayBillGenerator() {
        return new MockPayBillGenerator();
    }

    @Bean
    @ConditionalOnMissingBean
    public PayReconcileService payReconcileService(
            ExtPayMerchantMapper merchantMapper,
            ExtPayOrderMapper orderMapper,
            ExtPayRefundMapper refundMapper,
            ExtPayReconcileBatchMapper batchMapper,
            ExtPayReconcileDiffMapper diffMapper,
            MockPayBillGenerator mockBillGenerator,
            PayGatewayServiceImpl payGatewayService,
            PayTradeSettlementService settlementService,
            SolidExtPayProperties properties,
            Environment environment,
            PlatformTransactionManager transactionManager,
            ObjectProvider<PayTemplate> payTemplateProvider,
            ObjectProvider<PayBillParser> billParserProvider,
            ObjectProvider<SolidTenantProperties> tenantPropertiesProvider,
            ObjectProvider<Clock> clockProvider
    ) {
        return new PayReconcileService(
                merchantMapper,
                orderMapper,
                refundMapper,
                batchMapper,
                diffMapper,
                mockBillGenerator,
                payGatewayService,
                settlementService,
                properties,
                environment,
                transactionManager,
                payTemplateProvider,
                billParserProvider,
                tenantPropertiesProvider,
                clockProvider.getIfAvailable(Clock::systemDefaultZone)
        );
    }

    @Bean
    @ConditionalOnMissingBean
    public PaySandboxService paySandboxService(
            ExtPayMerchantMapper merchantMapper,
            ExtPayOrderMapper orderMapper,
            PayMerchantCodec merchantCodec,
            MockPayChannelExecutor mockExecutor,
            PayGatewayServiceImpl payGatewayService,
            PayNotifyService payNotifyService,
            SolidExtPayProperties properties,
            Environment environment,
            ObjectProvider<SolidTenantProperties> tenantPropertiesProvider,
            ObjectProvider<Clock> clockProvider
    ) {
        return new PaySandboxService(
                merchantMapper,
                orderMapper,
                merchantCodec,
                mockExecutor,
                payGatewayService,
                payNotifyService,
                properties,
                environment,
                tenantPropertiesProvider,
                clockProvider.getIfAvailable(Clock::systemDefaultZone)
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

    /**
     * 可选 Redis 分布式定时任务互斥锁装配配置（仅当容器存在 {@code StringRedisTemplate} 时激活）。
     */
    @Configuration(proxyBeanMethods = false)
    @ConditionalOnClass(name = "org.springframework.data.redis.core.StringRedisTemplate")
    @ConditionalOnBean(type = "org.springframework.data.redis.core.StringRedisTemplate")
    @ConditionalOnProperty(prefix = "ateng.solid.ext.pay", name = "enabled", havingValue = "true")
    static class RedisPaySchedulerLockConfiguration {

        @Bean
        @ConditionalOnMissingBean(PaySchedulerLock.class)
        public PaySchedulerLock redisPaySchedulerLock(StringRedisTemplate stringRedisTemplate) {
            return new io.github.atengk.solid.ext.pay.scheduler.RedisPaySchedulerLock(stringRedisTemplate);
        }
    }

    /**
     * 支付中心超时扫单关单与通知日志低峰分批清理定时任务配置。
     */
    @Configuration(proxyBeanMethods = false)
    @EnableScheduling
    @ConditionalOnProperty(prefix = "ateng.solid.ext.pay", name = "enabled", havingValue = "true")
    static class PaySchedulingConfiguration {

        @Bean
        @ConditionalOnMissingBean
        public PayOrderExpireScanScheduler payOrderExpireScanScheduler(
                ExtPayOrderMapper orderMapper,
                PayGatewayServiceImpl payGatewayService,
                SolidExtPayProperties properties,
                ObjectProvider<PaySchedulerLock> schedulerLockProvider,
                ObjectProvider<Clock> clockProvider
        ) {
            return new PayOrderExpireScanScheduler(
                    orderMapper,
                    payGatewayService,
                    properties,
                    schedulerLockProvider,
                    clockProvider.getIfAvailable(Clock::systemDefaultZone)
            );
        }

        @Bean
        @ConditionalOnMissingBean
        public PayNotifyLogCleanupScheduler payNotifyLogCleanupScheduler(
                ExtPayNotifyLogMapper notifyLogMapper,
                SolidExtPayProperties properties,
                ObjectProvider<PaySchedulerLock> schedulerLockProvider,
                ObjectProvider<Clock> clockProvider
        ) {
            return new PayNotifyLogCleanupScheduler(
                    notifyLogMapper,
                    properties,
                    schedulerLockProvider,
                    clockProvider.getIfAvailable(Clock::systemDefaultZone)
            );
        }

        @Bean
        @ConditionalOnMissingBean
        public PayReconcileScheduler payReconcileScheduler(
                ExtPayMerchantMapper merchantMapper,
                PayReconcileService reconcileService,
                SolidExtPayProperties properties,
                ObjectProvider<PaySchedulerLock> schedulerLockProvider,
                ObjectProvider<Clock> clockProvider
        ) {
            return new PayReconcileScheduler(
                    merchantMapper,
                    reconcileService,
                    properties,
                    schedulerLockProvider,
                    clockProvider.getIfAvailable(Clock::systemDefaultZone)
            );
        }
    }
}
