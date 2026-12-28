package io.github.atengk.solid.ext.mall.autoconfigure;

import io.github.atengk.boot.flyway.spi.FlywayModuleRegistration;
import io.github.atengk.boot.mybatisplus.properties.MybatisPlusProperties;
import io.github.atengk.boot.storage.properties.StorageProperties;
import io.github.atengk.boot.storage.template.StorageOperations;
import io.github.atengk.solid.common.properties.SolidTenantProperties;
import io.github.atengk.solid.common.spi.extension.ExtensionFlywayConventions;
import io.github.atengk.solid.common.spi.extension.SolidExtensionDescriptor;
import io.github.atengk.solid.common.spi.pay.PayGatewayService;
import io.github.atengk.solid.ext.mall.controller.MallAddressController;
import io.github.atengk.solid.ext.mall.controller.MallAfterSaleAdminController;
import io.github.atengk.solid.ext.mall.controller.MallAfterSaleController;
import io.github.atengk.solid.ext.mall.controller.MallBannerAdminController;
import io.github.atengk.solid.ext.mall.controller.MallCartController;
import io.github.atengk.solid.ext.mall.controller.MallCategoryAdminController;
import io.github.atengk.solid.ext.mall.controller.MallMediaAdminController;
import io.github.atengk.solid.ext.mall.controller.MallOrderAdminController;
import io.github.atengk.solid.ext.mall.controller.MallOrderController;
import io.github.atengk.solid.ext.mall.controller.MallProductAdminController;
import io.github.atengk.solid.ext.mall.controller.MallPublicController;
import io.github.atengk.solid.ext.mall.guard.ExtMallStartupAndProdGuard;
import io.github.atengk.solid.ext.mall.guard.MallMemberAccountDeletionGuard;
import io.github.atengk.solid.ext.mall.listener.MallPayEventListener;
import io.github.atengk.solid.ext.mall.mapper.ExtMallAddressMapper;
import io.github.atengk.solid.ext.mall.mapper.ExtMallAfterSaleMapper;
import io.github.atengk.solid.ext.mall.mapper.ExtMallBannerMapper;
import io.github.atengk.solid.ext.mall.mapper.ExtMallCartItemMapper;
import io.github.atengk.solid.ext.mall.mapper.ExtMallCategoryMapper;
import io.github.atengk.solid.ext.mall.mapper.ExtMallOrderItemMapper;
import io.github.atengk.solid.ext.mall.mapper.ExtMallOrderMapper;
import io.github.atengk.solid.ext.mall.mapper.ExtMallSkuMapper;
import io.github.atengk.solid.ext.mall.mapper.ExtMallSpuMapper;
import io.github.atengk.solid.ext.mall.properties.SolidExtMallProperties;
import io.github.atengk.solid.ext.mall.scheduler.MallOrderMaintenanceScheduler;
import io.github.atengk.solid.ext.mall.service.MallAddressService;
import io.github.atengk.solid.ext.mall.service.MallAfterSaleAdminService;
import io.github.atengk.solid.ext.mall.service.MallAfterSaleLifecycleService;
import io.github.atengk.solid.ext.mall.service.MallAfterSaleService;
import io.github.atengk.solid.ext.mall.service.MallBannerAdminService;
import io.github.atengk.solid.ext.mall.service.MallCartService;
import io.github.atengk.solid.ext.mall.service.MallCategoryAdminService;
import io.github.atengk.solid.ext.mall.service.MallOrderAdminService;
import io.github.atengk.solid.ext.mall.service.MallOrderLifecycleService;
import io.github.atengk.solid.ext.mall.service.MallOrderPayService;
import io.github.atengk.solid.ext.mall.service.MallOrderService;
import io.github.atengk.solid.ext.mall.service.MallProductAdminService;
import io.github.atengk.solid.ext.mall.service.MallPublicBrowseService;
import io.github.atengk.solid.ext.mall.support.InMemoryMallDistributedLock;
import io.github.atengk.solid.ext.mall.support.InMemoryMallOrderTokenStore;
import io.github.atengk.solid.ext.mall.support.MallDistributedLock;
import io.github.atengk.solid.ext.mall.support.MallLockSupport;
import io.github.atengk.solid.ext.mall.support.MallMediaStorageHelper;
import io.github.atengk.solid.ext.mall.support.MallMediaUrlResolver;
import io.github.atengk.solid.ext.mall.support.MallOrderTokenStore;
import io.github.atengk.solid.ext.mall.support.MallProductJsonCodec;
import io.github.atengk.solid.ext.mall.support.MallTenantGuardSupport;
import io.github.atengk.solid.ext.mall.support.RedisMallDistributedLock;
import io.github.atengk.solid.ext.mall.support.RedisMallOrderTokenStore;
import io.github.atengk.solid.ext.member.api.service.RemoteMemberService;
import io.github.atengk.solid.system.api.service.RemoteExtensionService;
import io.github.atengk.solid.system.api.service.RemoteTenantService;
import lombok.extern.slf4j.Slf4j;
import org.mybatis.spring.annotation.MapperScan;
import org.springframework.beans.factory.ListableBeanFactory;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnClass;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.core.env.Environment;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.util.ClassUtils;

import java.time.Clock;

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
@Slf4j
@AutoConfiguration(
        afterName = {
                "org.springframework.boot.autoconfigure.data.redis.RedisAutoConfiguration",
                "io.github.atengk.boot.redis.autoconfigure.AtengRedisAutoConfiguration",
                "com.baomidou.mybatisplus.autoconfigure.MybatisPlusAutoConfiguration",
                "io.github.atengk.solid.ext.member.storage.autoconfigure.ExtMemberStorageAutoConfiguration"
        }
)
@ConditionalOnProperty(prefix = "ateng.solid.ext.mall", name = "enabled", havingValue = "true")
@EnableConfigurationProperties(SolidExtMallProperties.class)
@MapperScan("io.github.atengk.solid.ext.mall.mapper")
@Import({
        MallMediaAdminController.class,
        MallBannerAdminController.class,
        MallCategoryAdminController.class,
        MallProductAdminController.class,
        MallPublicController.class,
        MallCartController.class,
        MallAddressController.class,
        MallOrderController.class,
        MallOrderAdminController.class,
        MallAfterSaleController.class,
        MallAfterSaleAdminController.class
})
public class ExtMallAutoConfiguration {

    /**
     * 扩展唯一标识
     */
    public static final String EXTENSION_ID = "mall";

    private static final String STRING_REDIS_TEMPLATE_CLASS =
            "org.springframework.data.redis.core.StringRedisTemplate";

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

    @Bean
    @ConditionalOnMissingBean
    public MallTenantGuardSupport mallTenantGuardSupport(
            ObjectProvider<SolidTenantProperties> tenantPropertiesProvider,
            ObjectProvider<RemoteTenantService> remoteTenantServiceProvider,
            ObjectProvider<RemoteExtensionService> remoteExtensionServiceProvider
    ) {
        return new MallTenantGuardSupport(
                tenantPropertiesProvider,
                remoteTenantServiceProvider,
                remoteExtensionServiceProvider
        );
    }

    @Bean
    @ConditionalOnMissingBean
    public MallMediaUrlResolver mallMediaUrlResolver(
            ObjectProvider<StorageOperations> storageOperationsProvider,
            ObjectProvider<StorageProperties> storagePropertiesProvider,
            SolidExtMallProperties properties
    ) {
        return new MallMediaUrlResolver(storageOperationsProvider, storagePropertiesProvider, properties);
    }

    @Bean
    @ConditionalOnMissingBean
    public MallMediaStorageHelper mallMediaStorageHelper(
            ObjectProvider<StorageOperations> storageOperationsProvider,
            MallMediaUrlResolver mallMediaUrlResolver,
            SolidExtMallProperties properties
    ) {
        return new MallMediaStorageHelper(storageOperationsProvider, mallMediaUrlResolver, properties);
    }

    @Bean
    @ConditionalOnMissingBean
    public MallProductJsonCodec mallProductJsonCodec(MallMediaStorageHelper mallMediaStorageHelper) {
        return new MallProductJsonCodec(mallMediaStorageHelper);
    }

    @Bean
    @ConditionalOnMissingBean
    public MallBannerAdminService mallBannerAdminService(
            ExtMallBannerMapper bannerMapper,
            ExtMallSpuMapper spuMapper,
            ExtMallCategoryMapper categoryMapper,
            MallTenantGuardSupport mallTenantGuardSupport,
            MallMediaStorageHelper mallMediaStorageHelper,
            MallMediaUrlResolver mallMediaUrlResolver
    ) {
        return new MallBannerAdminService(
                bannerMapper,
                spuMapper,
                categoryMapper,
                mallTenantGuardSupport,
                mallMediaStorageHelper,
                mallMediaUrlResolver
        );
    }

    @Bean
    @ConditionalOnMissingBean
    public MallCategoryAdminService mallCategoryAdminService(
            ExtMallCategoryMapper categoryMapper,
            ExtMallSpuMapper spuMapper,
            MallTenantGuardSupport mallTenantGuardSupport,
            MallMediaStorageHelper mallMediaStorageHelper,
            MallMediaUrlResolver mallMediaUrlResolver
    ) {
        return new MallCategoryAdminService(
                categoryMapper,
                spuMapper,
                mallTenantGuardSupport,
                mallMediaStorageHelper,
                mallMediaUrlResolver
        );
    }

    @Bean
    @ConditionalOnMissingBean
    public MallProductAdminService mallProductAdminService(
            ExtMallSpuMapper spuMapper,
            ExtMallSkuMapper skuMapper,
            ExtMallCategoryMapper categoryMapper,
            ExtMallOrderItemMapper orderItemMapper,
            ExtMallOrderMapper orderMapper,
            ExtMallAfterSaleMapper afterSaleMapper,
            MallTenantGuardSupport mallTenantGuardSupport,
            MallMediaStorageHelper mallMediaStorageHelper,
            MallMediaUrlResolver mallMediaUrlResolver,
            MallProductJsonCodec mallProductJsonCodec,
            ObjectProvider<TransactionTemplate> transactionTemplateProvider
    ) {
        return new MallProductAdminService(
                spuMapper,
                skuMapper,
                categoryMapper,
                orderItemMapper,
                orderMapper,
                afterSaleMapper,
                mallTenantGuardSupport,
                mallMediaStorageHelper,
                mallMediaUrlResolver,
                mallProductJsonCodec,
                transactionTemplateProvider.getIfAvailable()
        );
    }

    @Bean
    @ConditionalOnMissingBean
    public MallPublicBrowseService mallPublicBrowseService(
            ExtMallBannerMapper bannerMapper,
            ExtMallCategoryMapper categoryMapper,
            ExtMallSpuMapper spuMapper,
            ExtMallSkuMapper skuMapper,
            MallTenantGuardSupport mallTenantGuardSupport,
            MallMediaUrlResolver mallMediaUrlResolver,
            MallProductJsonCodec mallProductJsonCodec
    ) {
        return new MallPublicBrowseService(
                bannerMapper,
                categoryMapper,
                spuMapper,
                skuMapper,
                mallTenantGuardSupport,
                mallMediaUrlResolver,
                mallProductJsonCodec
        );
    }

    /**
     * 在 Bean 实例化阶段延迟探测 {@code StringRedisTemplate}，
     * 避免宿主全包 {@code @ComponentScan} 提前解析嵌套 {@code @Configuration} 导致误降级内存锁。
     *
     * @param beanFactory 容器 Bean 工厂
     * @return Redis 分布式锁或单机内存锁降级实现
     */
    @Bean
    @ConditionalOnMissingBean(MallDistributedLock.class)
    public MallDistributedLock mallDistributedLock(ListableBeanFactory beanFactory) {
        if (ClassUtils.isPresent(STRING_REDIS_TEMPLATE_CLASS, ExtMallAutoConfiguration.class.getClassLoader())) {
            MallDistributedLock redisLock = RedisMallInfraFactory.createLockIfAvailable(beanFactory);
            if (redisLock != null) {
                log.info("ext-mall 检测到 StringRedisTemplate，已激活分布式 Redis 锁 (RedisMallDistributedLock)");
                return redisLock;
            }
        }
        log.warn("ext-mall 未检测到 StringRedisTemplate，已降级为单机内存锁 (InMemoryMallDistributedLock)");
        return new InMemoryMallDistributedLock();
    }

    /**
     * 在 Bean 实例化阶段延迟探测 {@code StringRedisTemplate}，
     * 避免宿主全包 {@code @ComponentScan} 提前解析嵌套 {@code @Configuration} 导致误降级内存防重令牌存储。
     *
     * @param beanFactory 容器 Bean 工厂
     * @return Redis 分布式防重令牌存储或单机内存降级实现
     */
    @Bean
    @ConditionalOnMissingBean(MallOrderTokenStore.class)
    public MallOrderTokenStore mallOrderTokenStore(ListableBeanFactory beanFactory) {
        if (ClassUtils.isPresent(STRING_REDIS_TEMPLATE_CLASS, ExtMallAutoConfiguration.class.getClassLoader())) {
            MallOrderTokenStore redisStore = RedisMallInfraFactory.createTokenStoreIfAvailable(beanFactory);
            if (redisStore != null) {
                log.info("ext-mall 检测到 StringRedisTemplate，已激活分布式 Redis 订单防重令牌存储 (RedisMallOrderTokenStore)");
                return redisStore;
            }
        }
        log.warn("ext-mall 未检测到 StringRedisTemplate，已降级为单机内存订单防重令牌存储 (InMemoryMallOrderTokenStore)");
        return new InMemoryMallOrderTokenStore();
    }

    private static final class RedisMallInfraFactory {

        private static MallDistributedLock createLockIfAvailable(ListableBeanFactory beanFactory) {
            org.springframework.data.redis.core.StringRedisTemplate template =
                    beanFactory.getBeanProvider(org.springframework.data.redis.core.StringRedisTemplate.class)
                            .getIfAvailable();
            return template != null ? new RedisMallDistributedLock(template) : null;
        }

        private static MallOrderTokenStore createTokenStoreIfAvailable(ListableBeanFactory beanFactory) {
            org.springframework.data.redis.core.StringRedisTemplate template =
                    beanFactory.getBeanProvider(org.springframework.data.redis.core.StringRedisTemplate.class)
                            .getIfAvailable();
            return template != null ? new RedisMallOrderTokenStore(template) : null;
        }
    }

    @Bean
    @ConditionalOnMissingBean
    public MallLockSupport mallLockSupport(MallDistributedLock mallDistributedLock) {
        return new MallLockSupport(mallDistributedLock);
    }

    @Bean
    @ConditionalOnMissingBean
    public MallCartService mallCartService(
            ExtMallCartItemMapper cartItemMapper,
            ExtMallSpuMapper spuMapper,
            ExtMallSkuMapper skuMapper,
            MallTenantGuardSupport mallTenantGuardSupport,
            MallMediaUrlResolver mallMediaUrlResolver,
            SolidExtMallProperties properties
    ) {
        return new MallCartService(
                cartItemMapper,
                spuMapper,
                skuMapper,
                mallTenantGuardSupport,
                mallMediaUrlResolver,
                properties
        );
    }

    @Bean
    @ConditionalOnMissingBean
    public MallAddressService mallAddressService(
            ExtMallAddressMapper addressMapper,
            MallTenantGuardSupport mallTenantGuardSupport,
            SolidExtMallProperties properties,
            ObjectProvider<TransactionTemplate> transactionTemplateProvider
    ) {
        return new MallAddressService(
                addressMapper,
                mallTenantGuardSupport,
                properties,
                transactionTemplateProvider.getIfAvailable()
        );
    }

    @Bean
    @ConditionalOnMissingBean
    public MallOrderLifecycleService mallOrderLifecycleService(
            ExtMallOrderMapper orderMapper,
            ExtMallOrderItemMapper orderItemMapper,
            ExtMallSkuMapper skuMapper,
            ExtMallSpuMapper spuMapper,
            ObjectProvider<PayGatewayService> payGatewayServiceProvider,
            MallLockSupport mallLockSupport,
            SolidExtMallProperties properties,
            Environment environment,
            ObjectProvider<TransactionTemplate> transactionTemplateProvider
    ) {
        return new MallOrderLifecycleService(
                orderMapper,
                orderItemMapper,
                skuMapper,
                spuMapper,
                payGatewayServiceProvider,
                mallLockSupport,
                properties,
                environment,
                transactionTemplateProvider.getIfAvailable()
        );
    }

    @Bean
    @ConditionalOnMissingBean
    public MallOrderService mallOrderService(
            ExtMallOrderMapper orderMapper,
            ExtMallOrderItemMapper orderItemMapper,
            ExtMallSpuMapper spuMapper,
            ExtMallSkuMapper skuMapper,
            ExtMallCartItemMapper cartItemMapper,
            ExtMallAddressMapper addressMapper,
            ExtMallAfterSaleMapper afterSaleMapper,
            MallTenantGuardSupport mallTenantGuardSupport,
            MallMediaUrlResolver mallMediaUrlResolver,
            MallOrderTokenStore mallOrderTokenStore,
            MallOrderLifecycleService mallOrderLifecycleService,
            SolidExtMallProperties properties,
            ObjectProvider<TransactionTemplate> transactionTemplateProvider
    ) {
        return new MallOrderService(
                orderMapper,
                orderItemMapper,
                spuMapper,
                skuMapper,
                cartItemMapper,
                addressMapper,
                afterSaleMapper,
                mallTenantGuardSupport,
                mallMediaUrlResolver,
                mallOrderTokenStore,
                mallOrderLifecycleService,
                properties,
                transactionTemplateProvider.getIfAvailable()
        );
    }

    @Bean
    @ConditionalOnMissingBean
    public MallOrderPayService mallOrderPayService(
            ExtMallOrderMapper orderMapper,
            ExtMallOrderItemMapper orderItemMapper,
            MallTenantGuardSupport mallTenantGuardSupport,
            MallLockSupport mallLockSupport,
            MallOrderLifecycleService mallOrderLifecycleService,
            ObjectProvider<RemoteMemberService> remoteMemberServiceProvider,
            SolidExtMallProperties properties
    ) {
        return new MallOrderPayService(
                orderMapper,
                orderItemMapper,
                mallTenantGuardSupport,
                mallLockSupport,
                mallOrderLifecycleService,
                remoteMemberServiceProvider,
                properties
        );
    }

    @Bean
    @ConditionalOnMissingBean
    public MallOrderAdminService mallOrderAdminService(
            ExtMallOrderMapper orderMapper,
            ExtMallOrderItemMapper orderItemMapper,
            ExtMallAfterSaleMapper afterSaleMapper,
            MallTenantGuardSupport mallTenantGuardSupport,
            MallMediaUrlResolver mallMediaUrlResolver,
            ObjectProvider<RemoteMemberService> remoteMemberServiceProvider
    ) {
        return new MallOrderAdminService(
                orderMapper,
                orderItemMapper,
                afterSaleMapper,
                mallTenantGuardSupport,
                mallMediaUrlResolver,
                remoteMemberServiceProvider
        );
    }

    @Bean
    @ConditionalOnMissingBean
    public MallAfterSaleLifecycleService mallAfterSaleLifecycleService(
            ExtMallAfterSaleMapper afterSaleMapper,
            ExtMallOrderMapper orderMapper,
            ExtMallOrderItemMapper orderItemMapper,
            ExtMallSkuMapper skuMapper,
            ExtMallSpuMapper spuMapper,
            ObjectProvider<PayGatewayService> payGatewayServiceProvider,
            ObjectProvider<TransactionTemplate> transactionTemplateProvider
    ) {
        return new MallAfterSaleLifecycleService(
                afterSaleMapper,
                orderMapper,
                orderItemMapper,
                skuMapper,
                spuMapper,
                payGatewayServiceProvider,
                transactionTemplateProvider.getIfAvailable()
        );
    }

    @Bean
    @ConditionalOnMissingBean
    public MallAfterSaleService mallAfterSaleService(
            ExtMallAfterSaleMapper afterSaleMapper,
            ExtMallOrderMapper orderMapper,
            ExtMallOrderItemMapper orderItemMapper,
            MallTenantGuardSupport mallTenantGuardSupport,
            MallMediaStorageHelper mallMediaStorageHelper,
            MallMediaUrlResolver mallMediaUrlResolver,
            MallLockSupport mallLockSupport,
            SolidExtMallProperties properties,
            ObjectProvider<TransactionTemplate> transactionTemplateProvider
    ) {
        return new MallAfterSaleService(
                afterSaleMapper,
                orderMapper,
                orderItemMapper,
                mallTenantGuardSupport,
                mallMediaStorageHelper,
                mallMediaUrlResolver,
                mallLockSupport,
                properties,
                transactionTemplateProvider.getIfAvailable(),
                Clock.systemDefaultZone()
        );
    }

    @Bean
    @ConditionalOnMissingBean
    public MallAfterSaleAdminService mallAfterSaleAdminService(
            ExtMallAfterSaleMapper afterSaleMapper,
            ExtMallOrderMapper orderMapper,
            ExtMallOrderItemMapper orderItemMapper,
            MallTenantGuardSupport mallTenantGuardSupport,
            MallMediaUrlResolver mallMediaUrlResolver,
            MallLockSupport mallLockSupport,
            MallAfterSaleLifecycleService mallAfterSaleLifecycleService,
            ObjectProvider<RemoteMemberService> remoteMemberServiceProvider,
            ObjectProvider<TransactionTemplate> transactionTemplateProvider
    ) {
        return new MallAfterSaleAdminService(
                afterSaleMapper,
                orderMapper,
                orderItemMapper,
                mallTenantGuardSupport,
                mallMediaUrlResolver,
                mallLockSupport,
                mallAfterSaleLifecycleService,
                remoteMemberServiceProvider,
                transactionTemplateProvider.getIfAvailable()
        );
    }

    @Bean
    @ConditionalOnMissingBean
    public MallOrderMaintenanceScheduler mallOrderMaintenanceScheduler(
            ExtMallOrderMapper orderMapper,
            ExtMallAfterSaleMapper afterSaleMapper,
            MallOrderLifecycleService mallOrderLifecycleService,
            MallAfterSaleLifecycleService mallAfterSaleLifecycleService,
            MallLockSupport mallLockSupport,
            SolidExtMallProperties properties
    ) {
        return new MallOrderMaintenanceScheduler(
                orderMapper,
                afterSaleMapper,
                mallOrderLifecycleService,
                mallAfterSaleLifecycleService,
                mallLockSupport,
                properties,
                Clock.systemDefaultZone()
        );
    }

    @Bean
    @ConditionalOnMissingBean
    public MallPayEventListener mallPayEventListener(
            MallOrderLifecycleService mallOrderLifecycleService,
            MallAfterSaleLifecycleService mallAfterSaleLifecycleService
    ) {
        return new MallPayEventListener(mallOrderLifecycleService, mallAfterSaleLifecycleService);
    }

    /**
     * 注册商城会员注销前置阻断守卫（仅按具体实现类去重，不独占 SPI 接口以便其他扩展并存）。
     *
     * @param orderMapper     订单主表 Mapper
     * @param afterSaleMapper 售后单据 Mapper
     * @return {@link MallMemberAccountDeletionGuard}
     */
    @Bean
    @ConditionalOnMissingBean(MallMemberAccountDeletionGuard.class)
    public MallMemberAccountDeletionGuard mallMemberAccountDeletionGuard(
            ExtMallOrderMapper orderMapper,
            ExtMallAfterSaleMapper afterSaleMapper
    ) {
        return new MallMemberAccountDeletionGuard(orderMapper, afterSaleMapper);
    }
}
