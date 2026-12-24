package io.github.atengk.solid.ext.member.storage.autoconfigure;

import io.github.atengk.boot.flyway.spi.FlywayModuleRegistration;
import io.github.atengk.boot.mybatisplus.properties.MybatisPlusProperties;
import io.github.atengk.boot.storage.template.StorageOperations;
import io.github.atengk.boot.wechat.mp.spi.WechatMpConfigProvider;
import io.github.atengk.boot.wechat.mp.template.WechatMpTemplate;
import io.github.atengk.solid.common.properties.SolidTenantProperties;
import io.github.atengk.solid.common.spi.extension.ExtensionFlywayConventions;
import io.github.atengk.solid.common.spi.extension.SolidExtensionDescriptor;
import io.github.atengk.solid.ext.member.api.properties.SolidExtMemberProperties;
import io.github.atengk.solid.ext.member.api.service.RemoteMemberAuthService;
import io.github.atengk.solid.ext.member.api.service.RemoteMemberService;
import io.github.atengk.solid.ext.member.api.store.MemberSmsOtpStore;
import io.github.atengk.solid.ext.member.storage.controller.MemberAdminController;
import io.github.atengk.solid.ext.member.storage.controller.MemberClientAdminController;
import io.github.atengk.solid.ext.member.storage.controller.MemberProfileController;
import io.github.atengk.solid.ext.member.storage.guard.ExtMemberStorageProdFailFastGuard;
import io.github.atengk.solid.ext.member.storage.mapper.ExtMemberClientMapper;
import io.github.atengk.solid.ext.member.storage.mapper.ExtMemberIdentityMapper;
import io.github.atengk.solid.ext.member.storage.mapper.ExtMemberUserMapper;
import io.github.atengk.solid.ext.member.storage.provider.DbWechatMpConfigProvider;
import io.github.atengk.solid.ext.member.storage.service.MemberAdminService;
import io.github.atengk.solid.ext.member.storage.service.MemberClientAdminService;
import io.github.atengk.solid.ext.member.storage.service.MemberProfileService;
import io.github.atengk.solid.ext.member.storage.service.RemoteMemberAuthServiceImpl;
import io.github.atengk.solid.ext.member.storage.service.RemoteMemberServiceImpl;
import io.github.atengk.solid.ext.member.storage.support.MemberAvatarStorageHelper;
import io.github.atengk.solid.ext.member.storage.support.MemberAvatarUrlResolver;
import io.github.atengk.solid.ext.member.storage.support.MemberTenantRouteResolver;
import io.github.atengk.solid.ext.member.storage.support.MemberWechatEvictSupport;
import io.github.atengk.solid.ext.member.storage.support.RedisReadOnlyMemberSmsOtpStore;
import io.github.atengk.solid.system.api.service.RemoteExtensionService;
import io.github.atengk.solid.system.api.service.RemoteTenantService;
import org.mybatis.spring.annotation.MapperScan;
import org.springframework.beans.factory.ListableBeanFactory;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnClass;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingClass;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Import;
import org.springframework.core.env.Environment;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * {@code ext-member-storage} 持久层、微信小程序动态配置托管、后台 14 端点与生产守卫自动装配入口。
 * <p>
 * 仅本模块唯一注册 {@link SolidExtensionDescriptor}（{@code id = "member"}、{@code isTenantPackageGated = true}），
 * 防止单体同时装配认证与存储切片时触发重复扩展 ID 启动报错。
 * </p>
 *
 * @author Ateng
 * @since 2026-12-24
 */
@AutoConfiguration(
        beforeName = "io.github.atengk.boot.wechat.mp.autoconfigure.AtengWechatMpAutoConfiguration",
        afterName = {
                "org.springframework.boot.autoconfigure.data.redis.RedisAutoConfiguration",
                "com.baomidou.mybatisplus.autoconfigure.MybatisPlusAutoConfiguration",
                "io.github.atengk.solid.ext.member.auth.autoconfigure.ExtMemberAuthAutoConfiguration"
        }
)
@ConditionalOnProperty(prefix = "ateng.solid.ext.member", name = "enabled", havingValue = "true")
@EnableConfigurationProperties(SolidExtMemberProperties.class)
@MapperScan("io.github.atengk.solid.ext.member.storage.mapper")
@Import({
        MemberAdminController.class,
        MemberClientAdminController.class,
        MemberProfileController.class
})
public class ExtMemberStorageAutoConfiguration {

    /**
     * 扩展唯一标识
     */
    public static final String EXTENSION_ID = "member";

    /**
     * C 端会员底座独立 Flyway 迁移执行顺位（260）
     */
    public static final int MEMBER_FLYWAY_ORDER = ExtensionFlywayConventions.DEFAULT_MODULE_ORDER + 160;

    /**
     * 注册双库独立 Flyway 迁移模块。
     *
     * @return {@link FlywayModuleRegistration}
     */
    @Bean
    @ConditionalOnClass(FlywayModuleRegistration.class)
    public FlywayModuleRegistration extMemberFlywayRegistration() {
        return FlywayModuleRegistration.builder(ExtensionFlywayConventions.moduleName(EXTENSION_ID))
                .locations(ExtensionFlywayConventions.migrationLocation(EXTENSION_ID))
                .table(ExtensionFlywayConventions.historyTableName(EXTENSION_ID))
                .baselineOnMigrate(true)
                .baselineVersion(ExtensionFlywayConventions.DEFAULT_BASELINE_VERSION)
                .order(MEMBER_FLYWAY_ORDER)
                .build();
    }

    /**
     * 唯一注册 {@code ext-member} 扩展描述符（登录前不暴露至后台登录页、双形态前端可见、受租户套餐门控）。
     *
     * @return {@link SolidExtensionDescriptor}
     */
    @Bean
    @ConditionalOnMissingBean(name = "extMemberDescriptor")
    public SolidExtensionDescriptor extMemberDescriptor() {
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
    @ConditionalOnMissingBean(WechatMpConfigProvider.class)
    public DbWechatMpConfigProvider dbWechatMpConfigProvider(ExtMemberClientMapper clientMapper) {
        return new DbWechatMpConfigProvider(clientMapper);
    }

    @Bean
    @ConditionalOnMissingBean
    public MemberWechatEvictSupport memberWechatEvictSupport(ObjectProvider<WechatMpTemplate> wechatMpTemplateProvider) {
        return new MemberWechatEvictSupport(wechatMpTemplateProvider);
    }

    @Bean
    @ConditionalOnMissingBean
    public MemberAvatarUrlResolver memberAvatarUrlResolver(ObjectProvider<StorageOperations> storageOperationsProvider) {
        return new MemberAvatarUrlResolver(storageOperationsProvider);
    }

    @Bean
    @ConditionalOnMissingBean
    public MemberAvatarStorageHelper memberAvatarStorageHelper(
            ObjectProvider<StorageOperations> storageOperationsProvider,
            MemberAvatarUrlResolver memberAvatarUrlResolver,
            SolidExtMemberProperties properties
    ) {
        return new MemberAvatarStorageHelper(storageOperationsProvider, memberAvatarUrlResolver, properties);
    }

    /**
     * Cloud 微服务态（无 {@code ext-member-auth}）自动装配只读共享 Redis 短信核销存储；
     * 单体态因 {@code afterName} 排在 {@code ExtMemberAuthAutoConfiguration} 之后，直接共享认证切片注册的 Bean。
     */
    @Configuration(proxyBeanMethods = false)
    @ConditionalOnClass(StringRedisTemplate.class)
    @ConditionalOnMissingClass("io.github.atengk.solid.ext.member.auth.autoconfigure.ExtMemberAuthAutoConfiguration")
    static class ReadOnlySmsOtpStoreConfiguration {

        @Bean
        @ConditionalOnBean(StringRedisTemplate.class)
        @ConditionalOnMissingBean(MemberSmsOtpStore.class)
        public MemberSmsOtpStore redisReadOnlyMemberSmsOtpStore(StringRedisTemplate stringRedisTemplate) {
            return new RedisReadOnlyMemberSmsOtpStore(stringRedisTemplate);
        }
    }

    @Bean
    @ConditionalOnMissingBean
    public MemberTenantRouteResolver memberTenantRouteResolver(
            ExtMemberClientMapper clientMapper,
            ObjectProvider<SolidTenantProperties> tenantPropertiesProvider,
            ObjectProvider<RemoteTenantService> remoteTenantServiceProvider,
            ObjectProvider<RemoteExtensionService> remoteExtensionServiceProvider,
            ObjectProvider<SolidExtensionDescriptor> extensionDescriptorsProvider
    ) {
        return new MemberTenantRouteResolver(
                clientMapper,
                tenantPropertiesProvider,
                remoteTenantServiceProvider,
                remoteExtensionServiceProvider,
                extensionDescriptorsProvider
        );
    }

    @Bean
    @ConditionalOnMissingBean(RemoteMemberService.class)
    public RemoteMemberServiceImpl remoteMemberService(
            ExtMemberUserMapper userMapper,
            ExtMemberIdentityMapper identityMapper,
            MemberAvatarUrlResolver avatarUrlResolver
    ) {
        return new RemoteMemberServiceImpl(userMapper, identityMapper, avatarUrlResolver);
    }

    @Bean
    @ConditionalOnMissingBean(RemoteMemberAuthService.class)
    public RemoteMemberAuthServiceImpl remoteMemberAuthService(
            ExtMemberUserMapper userMapper,
            ExtMemberIdentityMapper identityMapper,
            MemberTenantRouteResolver routeResolver,
            MemberAvatarUrlResolver avatarUrlResolver,
            ObjectProvider<WechatMpTemplate> wechatMpTemplateProvider,
            SolidExtMemberProperties properties,
            Environment environment,
            ObjectProvider<TransactionTemplate> transactionTemplateProvider
    ) {
        return new RemoteMemberAuthServiceImpl(
                userMapper,
                identityMapper,
                routeResolver,
                avatarUrlResolver,
                wechatMpTemplateProvider,
                properties,
                environment,
                transactionTemplateProvider.getIfAvailable()
        );
    }

    @Bean
    @ConditionalOnMissingBean
    public MemberAdminService memberAdminService(
            ExtMemberUserMapper userMapper,
            ExtMemberIdentityMapper identityMapper,
            MemberAvatarUrlResolver avatarUrlResolver
    ) {
        return new MemberAdminService(userMapper, identityMapper, avatarUrlResolver);
    }

    @Bean
    @ConditionalOnMissingBean
    public MemberClientAdminService memberClientAdminService(
            ExtMemberClientMapper clientMapper,
            ExtMemberIdentityMapper identityMapper,
            MemberWechatEvictSupport evictSupport,
            ObjectProvider<WechatMpTemplate> wechatMpTemplateProvider,
            ObjectProvider<TransactionTemplate> transactionTemplateProvider
    ) {
        return new MemberClientAdminService(
                clientMapper,
                identityMapper,
                evictSupport,
                wechatMpTemplateProvider,
                transactionTemplateProvider.getIfAvailable()
        );
    }

    @Bean
    @ConditionalOnMissingBean
    public MemberProfileService memberProfileService(
            ExtMemberUserMapper userMapper,
            ExtMemberIdentityMapper identityMapper,
            ExtMemberClientMapper clientMapper,
            MemberAvatarUrlResolver avatarUrlResolver,
            MemberAvatarStorageHelper avatarStorageHelper,
            MemberTenantRouteResolver routeResolver,
            RemoteMemberAuthServiceImpl remoteMemberAuthService,
            ObjectProvider<WechatMpTemplate> wechatMpTemplateProvider,
            ObjectProvider<MemberSmsOtpStore> otpStoreProvider,
            ObjectProvider<StorageOperations> storageOperationsProvider,
            SolidExtMemberProperties properties,
            ObjectProvider<TransactionTemplate> transactionTemplateProvider
    ) {
        return new MemberProfileService(
                userMapper,
                identityMapper,
                clientMapper,
                avatarUrlResolver,
                avatarStorageHelper,
                routeResolver,
                remoteMemberAuthService,
                wechatMpTemplateProvider,
                otpStoreProvider,
                storageOperationsProvider,
                properties,
                transactionTemplateProvider.getIfAvailable()
        );
    }

    @Bean
    @ConditionalOnMissingBean
    public ExtMemberStorageProdFailFastGuard extMemberStorageProdFailFastGuard(
            SolidExtMemberProperties properties,
            Environment environment,
            ListableBeanFactory beanFactory,
            ObjectProvider<MybatisPlusProperties> mybatisPlusPropertiesProvider
    ) {
        return new ExtMemberStorageProdFailFastGuard(
                properties,
                environment,
                beanFactory,
                mybatisPlusPropertiesProvider
        );
    }
}
