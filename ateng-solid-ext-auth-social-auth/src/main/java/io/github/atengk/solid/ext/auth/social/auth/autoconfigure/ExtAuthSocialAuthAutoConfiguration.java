package io.github.atengk.solid.ext.auth.social.auth.autoconfigure;

import com.fasterxml.jackson.databind.ObjectMapper;
import io.github.atengk.boot.social.properties.AtengSocialProperties;
import io.github.atengk.boot.social.spi.SocialAppConfigProvider;
import io.github.atengk.boot.social.state.SocialStateStore;
import io.github.atengk.boot.social.template.SocialAuthTemplate;
import io.github.atengk.solid.common.spi.auth.AuthKernelSupport;
import io.github.atengk.solid.common.spi.extension.SolidExtensionDescriptor;
import io.github.atengk.solid.ext.auth.social.api.service.RemoteSocialBindingService;
import io.github.atengk.solid.ext.auth.social.auth.config.SolidSocialAppConfigProvider;
import io.github.atengk.solid.ext.auth.social.auth.controller.ExtAuthSocialController;
import io.github.atengk.solid.ext.auth.social.auth.grant.SocialAuthGrantHandler;
import io.github.atengk.solid.ext.auth.social.auth.guard.ExtAuthSocialProdFailFastGuard;
import io.github.atengk.solid.ext.auth.social.auth.hook.SocialBindPostAuthenticateHook;
import io.github.atengk.solid.ext.auth.social.auth.properties.SolidExtAuthSocialProperties;
import io.github.atengk.solid.ext.auth.social.auth.service.ExtAuthSocialService;
import io.github.atengk.solid.ext.auth.social.auth.store.InMemorySocialTicketStore;
import io.github.atengk.solid.ext.auth.social.auth.store.RedisSocialTicketStore;
import io.github.atengk.solid.ext.auth.social.auth.store.SocialTicketStore;
import io.github.atengk.solid.ext.auth.social.auth.support.SocialIdentityNormalizer;
import io.github.atengk.solid.ext.auth.social.auth.support.SocialRedirectOriginValidator;
import io.github.atengk.solid.system.api.service.RemotePermissionService;
import io.github.atengk.solid.system.api.service.RemoteUserService;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.ListableBeanFactory;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.boot.context.properties.bind.Binder;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Condition;
import org.springframework.context.annotation.ConditionContext;
import org.springframework.context.annotation.Conditional;
import org.springframework.context.annotation.Import;
import org.springframework.core.env.Environment;
import org.springframework.core.type.AnnotatedTypeMetadata;
import org.springframework.util.ClassUtils;
import org.springframework.util.StringUtils;

import java.time.Clock;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * 第三方社交登录扩展协议切片（{@code ext-auth-social-auth}）自动装配入口：
 * <ul>
 *   <li>严格受 {@code ateng.solid.ext.auth-social.enabled=true} 守卫，关闭态零组件装配；</li>
 *   <li>仅当至少存在 1 个 {@code providers.<key>.enabled=true} 时注册登录前 {@link SolidExtensionDescriptor}（零密钥只读渠道清单）；</li>
 *   <li>延迟探测容器 {@code StringRedisTemplate} 注册分布式 Redis Lua 票据存储或有界内存降级存储。</li>
 * </ul>
 *
 * @author Ateng
 * @since 2026-12-08
 */
@Slf4j
@AutoConfiguration(afterName = {
        "org.springframework.boot.autoconfigure.data.redis.RedisAutoConfiguration",
        "org.springframework.boot.autoconfigure.jackson.JacksonAutoConfiguration",
        "io.github.atengk.boot.social.autoconfigure.AtengSocialAutoConfiguration"
})
@EnableConfigurationProperties(SolidExtAuthSocialProperties.class)
@ConditionalOnProperty(prefix = "ateng.solid.ext.auth-social", name = "enabled", havingValue = "true")
@Import(ExtAuthSocialController.class)
public class ExtAuthSocialAuthAutoConfiguration {

    /**
     * 扩展唯一标识
     */
    public static final String EXTENSION_ID = "auth-social";

    private static final String STRING_REDIS_TEMPLATE_CLASS =
            "org.springframework.data.redis.core.StringRedisTemplate";

    /**
     * 仅当至少存在一个 {@code enabled=true} 社交渠道时注册登录前公开扩展描述符（零密钥元数据）。
     *
     * @param socialProperties 社交扩展配置属性
     * @return 登录前公开扩展描述符
     */
    @Bean
    @ConditionalOnMissingBean(name = "extAuthSocialDescriptor")
    @Conditional(AnySocialProviderEnabledCondition.class)
    public SolidExtensionDescriptor extAuthSocialDescriptor(SolidExtAuthSocialProperties socialProperties) {
        return new SolidExtensionDescriptor() {
            @Override
            public String getExtensionId() {
                return EXTENSION_ID;
            }

            @Override
            public boolean exposeBeforeLogin() {
                return true;
            }

            @Override
            public Map<String, Object> getBeforeLoginMetadata() {
                List<Map<String, Object>> providers = socialProperties.listEnabledProvidersSorted().stream()
                        .map(entry -> {
                            SolidExtAuthSocialProperties.ProviderItem item = entry.config();
                            String providerType = item.resolveNormalizedProviderType();
                            String displayName = StringUtils.hasText(item.getDisplayName())
                                    ? item.getDisplayName().trim()
                                    : entry.providerKey();
                            String icon = StringUtils.hasText(item.getIcon())
                                    ? item.getIcon().trim()
                                    : providerType.toLowerCase(Locale.ROOT);
                            return Map.<String, Object>of(
                                    "providerKey", entry.providerKey(),
                                    "providerType", providerType,
                                    "displayName", displayName,
                                    "icon", icon,
                                    "sort", item.getSort()
                            );
                        })
                        .toList();
                return Map.of("providers", providers);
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
     * 注册单源 {@link SocialAppConfigProvider} 桥接实现。
     *
     * @param socialProperties 社交扩展配置属性
     * @return 社交渠道配置提供器
     */
    @Bean
    @ConditionalOnMissingBean(SolidSocialAppConfigProvider.class)
    public SocialAppConfigProvider solidSocialAppConfigProvider(SolidExtAuthSocialProperties socialProperties) {
        return new SolidSocialAppConfigProvider(socialProperties);
    }

    /**
     * 注册 7 大平台外部身份归一器。
     *
     * @return 外部身份归一器
     */
    @Bean
    @ConditionalOnMissingBean
    public SocialIdentityNormalizer socialIdentityNormalizer() {
        return new SocialIdentityNormalizer();
    }

    /**
     * 注册动态回调与站内回跳 Origin 白名单校验器。
     *
     * @return 回调 Origin 校验器
     */
    @Bean
    @ConditionalOnMissingBean
    public SocialRedirectOriginValidator socialRedirectOriginValidator() {
        return new SocialRedirectOriginValidator();
    }

    /**
     * 注册社交直登/绑定双票据存储（延迟探测 {@code StringRedisTemplate} 防自动装配次序降级）。
     *
     * @param beanFactory          Bean 工厂
     * @param socialProperties     社交扩展配置属性
     * @param objectMapperProvider Jackson 序列化器提供器
     * @param clockProvider        时钟提供器
     * @return 分布式 Redis Lua 票据存储或有界内存降级存储
     */
    @Bean
    @ConditionalOnMissingBean(SocialTicketStore.class)
    public SocialTicketStore socialTicketStore(
            ListableBeanFactory beanFactory,
            SolidExtAuthSocialProperties socialProperties,
            ObjectProvider<ObjectMapper> objectMapperProvider,
            ObjectProvider<Clock> clockProvider
    ) {
        if (ClassUtils.isPresent(STRING_REDIS_TEMPLATE_CLASS, ExtAuthSocialAuthAutoConfiguration.class.getClassLoader())) {
            SocialTicketStore redisStore = RedisSocialTicketStoreFactory.createIfAvailable(
                    beanFactory, objectMapperProvider
            );
            if (redisStore != null) {
                log.info("ext-auth-social 检测到 StringRedisTemplate，已激活分布式 Redis Lua 社交票据存储 (RedisSocialTicketStore)");
                return redisStore;
            }
        }
        log.warn("ext-auth-social 未检测到 StringRedisTemplate，已降级为单机有界内存存储 (InMemorySocialTicketStore)");
        return new InMemorySocialTicketStore(
                clockProvider.getIfAvailable(Clock::systemUTC),
                socialProperties.getInMemoryMaxEntries()
        );
    }

    /**
     * 注册社交授权发起与回调编排服务。
     *
     * @param socialProperties                   社交扩展配置属性
     * @param authKernelSupport                  认证内核支撑 SPI
     * @param socialTicketStore                  社交双票据存储
     * @param socialIdentityNormalizer           7 平台身份归一器
     * @param socialRedirectOriginValidator      Origin 白名单校验器
     * @param socialAuthTemplateProvider         底座社交登录模板提供器
     * @param socialStateStoreProvider           底座防伪 state 存储提供器
     * @param remoteSocialBindingServiceProvider 绑定持久化远程服务提供器
     * @return 社交授权与回调编排服务
     */
    @Bean
    @ConditionalOnMissingBean
    public ExtAuthSocialService extAuthSocialService(
            SolidExtAuthSocialProperties socialProperties,
            AuthKernelSupport authKernelSupport,
            SocialTicketStore socialTicketStore,
            SocialIdentityNormalizer socialIdentityNormalizer,
            SocialRedirectOriginValidator socialRedirectOriginValidator,
            ObjectProvider<SocialAuthTemplate> socialAuthTemplateProvider,
            ObjectProvider<SocialStateStore> socialStateStoreProvider,
            ObjectProvider<RemoteSocialBindingService> remoteSocialBindingServiceProvider
    ) {
        return new ExtAuthSocialService(
                socialProperties,
                authKernelSupport,
                socialTicketStore,
                socialIdentityNormalizer,
                socialRedirectOriginValidator,
                socialAuthTemplateProvider,
                socialStateStoreProvider,
                remoteSocialBindingServiceProvider
        );
    }

    /**
     * 注册 {@code grantType = "social"} 社交直登授权策略处理器。
     *
     * @param authKernelSupport                  认证内核支撑 SPI
     * @param socialTicketStore                  社交双票据存储
     * @param remoteUserService                  用户定界查询契约
     * @param remotePermissionService            角色权限查询契约
     * @param remoteSocialBindingServiceProvider 绑定持久化远程服务提供器
     * @return 社交直登授权处理器
     */
    @Bean
    @ConditionalOnMissingBean
    public SocialAuthGrantHandler socialAuthGrantHandler(
            AuthKernelSupport authKernelSupport,
            SocialTicketStore socialTicketStore,
            RemoteUserService remoteUserService,
            RemotePermissionService remotePermissionService,
            ObjectProvider<RemoteSocialBindingService> remoteSocialBindingServiceProvider
    ) {
        return new SocialAuthGrantHandler(
                authKernelSupport,
                socialTicketStore,
                remoteUserService,
                remotePermissionService,
                remoteSocialBindingServiceProvider
        );
    }

    /**
     * 注册首次社交登录实名核验后置绑定钩子。
     *
     * @param authKernelSupport                  认证内核支撑 SPI
     * @param socialTicketStore                  社交双票据存储
     * @param remoteSocialBindingServiceProvider 绑定持久化远程服务提供器
     * @return 社交绑定后置钩子
     */
    @Bean
    @ConditionalOnMissingBean
    public SocialBindPostAuthenticateHook socialBindPostAuthenticateHook(
            AuthKernelSupport authKernelSupport,
            SocialTicketStore socialTicketStore,
            ObjectProvider<RemoteSocialBindingService> remoteSocialBindingServiceProvider
    ) {
        return new SocialBindPostAuthenticateHook(
                authKernelSupport,
                socialTicketStore,
                remoteSocialBindingServiceProvider
        );
    }

    /**
     * 注册生产环境启动期 6 项 Fail-Fast 防呆校验守卫。
     *
     * @param socialProperties              社交扩展配置属性
     * @param environment                   Spring 环境对象
     * @param beanFactory                   Bean 工厂
     * @param socialAuthTemplateProvider    底座社交登录模板提供器
     * @param socialStateStoreProvider      底座防伪 state 存储提供器
     * @param atengSocialPropertiesProvider 底座社交全局配置提供器
     * @return 生产 Fail-Fast 守卫
     */
    @Bean
    @ConditionalOnMissingBean
    public ExtAuthSocialProdFailFastGuard extAuthSocialProdFailFastGuard(
            SolidExtAuthSocialProperties socialProperties,
            Environment environment,
            ListableBeanFactory beanFactory,
            ObjectProvider<SocialAuthTemplate> socialAuthTemplateProvider,
            ObjectProvider<SocialStateStore> socialStateStoreProvider,
            ObjectProvider<AtengSocialProperties> atengSocialPropertiesProvider
    ) {
        return new ExtAuthSocialProdFailFastGuard(
                socialProperties,
                environment,
                beanFactory,
                socialAuthTemplateProvider,
                socialStateStoreProvider,
                atengSocialPropertiesProvider
        );
    }

    private static final class RedisSocialTicketStoreFactory {

        private static SocialTicketStore createIfAvailable(
                ListableBeanFactory beanFactory,
                ObjectProvider<ObjectMapper> objectMapperProvider
        ) {
            org.springframework.data.redis.core.StringRedisTemplate template =
                    beanFactory.getBeanProvider(org.springframework.data.redis.core.StringRedisTemplate.class)
                            .getIfAvailable();
            if (template == null) {
                return null;
            }
            ObjectMapper objectMapper = objectMapperProvider.getIfAvailable(ObjectMapper::new);
            return new RedisSocialTicketStore(template, objectMapper);
        }
    }

    /**
     * 判定是否开启总开关且配置了至少一个 {@code enabled=true} 社交渠道。
     */
    static final class AnySocialProviderEnabledCondition implements Condition {

        @Override
        public boolean matches(ConditionContext context, AnnotatedTypeMetadata metadata) {
            SolidExtAuthSocialProperties props = Binder.get(context.getEnvironment())
                    .bind("ateng.solid.ext.auth-social", SolidExtAuthSocialProperties.class)
                    .orElse(null);
            return props != null && props.isEnabled() && props.hasAnyEnabledProvider();
        }
    }
}
