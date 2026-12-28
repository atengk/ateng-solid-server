package io.github.atengk.solid.ext.member.storage.autoconfigure;

import io.github.atengk.boot.flyway.spi.FlywayModuleRegistration;
import io.github.atengk.boot.mybatisplus.properties.MybatisPlusProperties;
import io.github.atengk.boot.social.factory.SocialAppFactory;
import io.github.atengk.boot.social.http.SocialHttpClient;
import io.github.atengk.boot.social.properties.AtengSocialProperties;
import io.github.atengk.boot.social.spi.SocialAppConfigProvider;
import io.github.atengk.boot.social.template.SocialAuthTemplate;
import io.github.atengk.boot.storage.template.StorageOperations;
import io.github.atengk.boot.wechat.mp.spi.WechatMpConfigProvider;
import io.github.atengk.boot.wechat.mp.template.WechatMpTemplate;
import io.github.atengk.solid.common.properties.SolidTenantProperties;
import io.github.atengk.solid.common.spi.extension.ExtensionFlywayConventions;
import io.github.atengk.solid.common.spi.extension.SolidExtensionDescriptor;
import io.github.atengk.solid.common.spi.member.MemberAccountDeletionGuard;
import io.github.atengk.solid.ext.member.api.properties.SolidExtMemberProperties;
import io.github.atengk.solid.ext.member.api.service.RemoteMemberAuthService;
import io.github.atengk.solid.ext.member.api.service.RemoteMemberService;
import io.github.atengk.solid.ext.member.api.store.MemberSmsOtpStore;
import io.github.atengk.solid.ext.member.storage.controller.MemberAdminController;
import io.github.atengk.solid.ext.member.storage.controller.MemberAppVersionAdminController;
import io.github.atengk.solid.ext.member.storage.controller.MemberClientAdminController;
import io.github.atengk.solid.ext.member.storage.controller.MemberProfileController;
import io.github.atengk.solid.ext.member.storage.guard.ExtMemberStorageProdFailFastGuard;
import io.github.atengk.solid.ext.member.storage.mapper.ExtMemberAppVersionMapper;
import io.github.atengk.solid.ext.member.storage.mapper.ExtMemberClientMapper;
import io.github.atengk.solid.ext.member.storage.mapper.ExtMemberIdentityMapper;
import io.github.atengk.solid.ext.member.storage.mapper.ExtMemberUserMapper;
import io.github.atengk.solid.ext.member.storage.provider.DbMemberSocialAppConfigProvider;
import io.github.atengk.solid.ext.member.storage.provider.DbWechatMpConfigProvider;
import io.github.atengk.solid.ext.member.storage.service.MemberAdminService;
import io.github.atengk.solid.ext.member.storage.service.MemberAppVersionAdminService;
import io.github.atengk.solid.ext.member.storage.service.MemberClientAdminService;
import io.github.atengk.solid.ext.member.storage.service.MemberProfileService;
import io.github.atengk.solid.ext.member.storage.service.RemoteMemberAuthServiceImpl;
import io.github.atengk.solid.ext.member.storage.service.RemoteMemberServiceImpl;
import io.github.atengk.solid.ext.member.storage.support.MemberAvatarStorageHelper;
import io.github.atengk.solid.ext.member.storage.support.MemberAvatarUrlResolver;
import io.github.atengk.solid.ext.member.storage.support.MemberSocialLoginHelper;
import io.github.atengk.solid.ext.member.storage.support.MemberTenantRouteResolver;
import io.github.atengk.solid.ext.member.storage.support.MemberWechatEvictSupport;
import io.github.atengk.solid.system.api.service.RemoteExtensionService;
import io.github.atengk.solid.system.api.service.RemoteTenantService;
import org.mybatis.spring.annotation.MapperScan;
import org.springframework.beans.factory.ListableBeanFactory;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.SmartInitializingSingleton;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnClass;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.core.env.Environment;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.util.StringUtils;

import java.time.Clock;
import java.util.function.Function;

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
        MemberAppVersionAdminController.class,
        MemberProfileController.class
})
public class ExtMemberStorageAutoConfiguration {

    private static final String WECHAT_OPEN_ORIGIN = "https://api.weixin.qq.com";
    private static final String WECHAT_OPEN_OAUTH2_PREFIX = WECHAT_OPEN_ORIGIN + "/sns/oauth2/";
    private static final String WECHAT_OPEN_USERINFO_PREFIX = WECHAT_OPEN_ORIGIN + "/sns/userinfo";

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
    @ConditionalOnClass(SocialAppConfigProvider.class)
    @ConditionalOnMissingBean(DbMemberSocialAppConfigProvider.class)
    public DbMemberSocialAppConfigProvider dbMemberSocialAppConfigProvider(
            ExtMemberClientMapper clientMapper,
            SolidExtMemberProperties properties
    ) {
        return new DbMemberSocialAppConfigProvider(clientMapper, properties);
    }

    @Bean
    @ConditionalOnMissingBean
    public MemberWechatEvictSupport memberWechatEvictSupport(
            ObjectProvider<WechatMpTemplate> wechatMpTemplateProvider,
            ObjectProvider<SocialAppFactory> socialAppFactoryProvider
    ) {
        return new MemberWechatEvictSupport(wechatMpTemplateProvider, socialAppFactoryProvider);
    }

    /**
     * 仅在非生产环境且显式配置 {@code wechat-open-base-url} 时，
     * 向 {@link SocialHttpClient} 挂载精准微信开放平台前缀重写器以支持本地回环替身联调与 E2E。
     *
     * @param properties  会员扩展配置
     * @param environment Spring 运行环境
     * @param httpClients 社交 HTTP 客户端提供器
     * @return 启动后初始化回调
     */
    @Bean
    @ConditionalOnClass(SocialHttpClient.class)
    @ConditionalOnMissingBean(name = "memberWechatOpenUrlRewriterInitializer")
    public SmartInitializingSingleton memberWechatOpenUrlRewriterInitializer(
            SolidExtMemberProperties properties,
            Environment environment,
            ObjectProvider<SocialHttpClient> httpClients
    ) {
        return () -> {
            if (ExtMemberStorageProdFailFastGuard.isProdProfileActive(environment)
                    || !StringUtils.hasText(properties.getWechatOpenBaseUrl())) {
                return;
            }
            SocialHttpClient httpClient = httpClients.getIfAvailable();
            if (httpClient == null) {
                return;
            }
            httpClient.setUrlRewriter(buildWechatOpenUrlRewriter(properties.getWechatOpenBaseUrl()));
        };
    }

    /**
     * 构建仅命中微信开放平台 {@code /sns/oauth2/} 与 {@code /sns/userinfo} 的精准前缀 URL 重写器。
     *
     * @param baseUrl 目标回环或代理基址
     * @return URL 重写函数（非目标前缀原样透传）
     */
    public static Function<String, String> buildWechatOpenUrlRewriter(String baseUrl) {
        String trimmed = baseUrl.trim();
        String normalizedBase = trimmed.endsWith("/")
                ? trimmed.substring(0, trimmed.length() - 1)
                : trimmed;
        return url -> {
            if (!StringUtils.hasText(url)) {
                return url;
            }
            if (url.startsWith(WECHAT_OPEN_OAUTH2_PREFIX) || url.startsWith(WECHAT_OPEN_USERINFO_PREFIX)) {
                return normalizedBase + url.substring(WECHAT_OPEN_ORIGIN.length());
            }
            return url;
        };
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
    @ConditionalOnMissingBean
    public MemberSocialLoginHelper memberSocialLoginHelper(
            ObjectProvider<SocialAuthTemplate> socialAuthTemplateProvider
    ) {
        return new MemberSocialLoginHelper(socialAuthTemplateProvider);
    }

    @Bean
    @ConditionalOnMissingBean
    public MemberAppVersionAdminService memberAppVersionAdminService(
            ExtMemberAppVersionMapper versionMapper,
            ObjectProvider<TransactionTemplate> transactionTemplateProvider
    ) {
        return new MemberAppVersionAdminService(versionMapper, transactionTemplateProvider.getIfAvailable());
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
            ObjectProvider<TransactionTemplate> transactionTemplateProvider,
            MemberSocialLoginHelper socialLoginHelper,
            MemberAppVersionAdminService appVersionAdminService
    ) {
        return new RemoteMemberAuthServiceImpl(
                userMapper,
                identityMapper,
                routeResolver,
                avatarUrlResolver,
                wechatMpTemplateProvider,
                properties,
                environment,
                transactionTemplateProvider.getIfAvailable(),
                socialLoginHelper,
                appVersionAdminService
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
            ObjectProvider<TransactionTemplate> transactionTemplateProvider,
            MemberSocialLoginHelper socialLoginHelper,
            ObjectProvider<MemberAccountDeletionGuard> deletionGuardsProvider,
            ObjectProvider<Clock> clockProvider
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
                transactionTemplateProvider.getIfAvailable(),
                socialLoginHelper,
                deletionGuardsProvider,
                clockProvider != null ? clockProvider.getIfAvailable(Clock::systemUTC) : Clock.systemUTC()
        );
    }

    @Bean
    @ConditionalOnMissingBean
    public ExtMemberStorageProdFailFastGuard extMemberStorageProdFailFastGuard(
            SolidExtMemberProperties properties,
            Environment environment,
            ListableBeanFactory beanFactory,
            ObjectProvider<MybatisPlusProperties> mybatisPlusPropertiesProvider,
            ObjectProvider<AtengSocialProperties> atengSocialPropertiesProvider
    ) {
        return new ExtMemberStorageProdFailFastGuard(
                properties,
                environment,
                beanFactory,
                mybatisPlusPropertiesProvider,
                atengSocialPropertiesProvider
        );
    }
}
