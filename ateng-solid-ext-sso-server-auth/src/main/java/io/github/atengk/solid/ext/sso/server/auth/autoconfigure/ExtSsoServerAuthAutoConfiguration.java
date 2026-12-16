package io.github.atengk.solid.ext.sso.server.auth.autoconfigure;

import io.github.atengk.boot.oauth2.server.spi.OAuth2TokenStore;
import io.github.atengk.boot.oauth2.server.template.OAuth2ServerTemplate;
import io.github.atengk.solid.common.properties.SolidTenantProperties;
import io.github.atengk.solid.ext.sso.server.api.properties.SolidExtSsoServerProperties;
import io.github.atengk.solid.ext.sso.server.auth.cache.SsoAuthRuntimeCache;
import io.github.atengk.solid.ext.sso.server.auth.controller.SsoAuthorizeBridgeController;
import io.github.atengk.solid.ext.sso.server.auth.guard.ExtSsoAuthProdFailFastGuard;
import io.github.atengk.solid.ext.sso.server.auth.listener.SsoAuthPostLogoutHook;
import io.github.atengk.solid.ext.sso.server.auth.listener.SsoOAuth2LogoutEventListener;
import io.github.atengk.solid.ext.sso.server.auth.listener.SsoRuntimeSyncSubscriber;
import io.github.atengk.solid.ext.sso.server.auth.service.SsoAuthorizeBridgeService;
import io.github.atengk.solid.ext.sso.server.auth.web.SsoLogoutHintContextFilter;
import io.github.atengk.solid.ext.sso.server.auth.web.SsoRefreshTokenAvailabilityFilter;
import io.github.atengk.solid.system.api.service.RemoteUserService;
import org.springframework.beans.factory.ListableBeanFactory;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnClass;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.boot.web.servlet.FilterRegistrationBean;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Import;
import org.springframework.core.Ordered;
import org.springframework.core.env.Environment;
import org.springframework.data.redis.listener.RedisMessageListenerContainer;

import java.time.Clock;

/**
 * {@code ext-sso-server-auth} 主自动装配入口：注册两阶段同意桥接服务与控制器、
 * 登出钩子、RP-Initiated Logout 联动监听、刷新令牌可用态兜底过滤器、Pub/Sub 热同步订阅与 {@code prod} 守卫。
 *
 * @author Ateng
 * @since 2026-12-15
 */
@AutoConfiguration(afterName = {
        "io.github.atengk.boot.oauth2.server.autoconfigure.AtengOAuth2ServerAutoConfiguration",
        "org.springframework.boot.autoconfigure.data.redis.RedisAutoConfiguration",
        "io.github.atengk.boot.redis.autoconfigure.AtengRedisAutoConfiguration"
})
@ConditionalOnProperty(prefix = "ateng.solid.ext.sso-server", name = "enabled", havingValue = "true")
@EnableConfigurationProperties(SolidExtSsoServerProperties.class)
@Import({
        SsoAuthorizeBridgeController.class,
        SsoServerMonolithCorsConfiguration.class
})
public class ExtSsoServerAuthAutoConfiguration {

    @Bean
    @ConditionalOnMissingBean
    public SsoAuthorizeBridgeService ssoAuthorizeBridgeService(
            OAuth2ServerTemplate serverTemplate,
            SsoAuthRuntimeCache runtimeCache,
            ObjectProvider<RemoteUserService> remoteUserServiceProvider,
            ObjectProvider<SolidTenantProperties> tenantPropertiesProvider,
            ObjectProvider<Clock> clockProvider
    ) {
        return new SsoAuthorizeBridgeService(
                serverTemplate, runtimeCache, remoteUserServiceProvider, tenantPropertiesProvider, clockProvider);
    }

    @Bean
    @ConditionalOnMissingBean
    public SsoAuthPostLogoutHook ssoAuthPostLogoutHook(
            ObjectProvider<OAuth2TokenStore> tokenStoreProvider,
            ObjectProvider<Clock> clockProvider
    ) {
        return new SsoAuthPostLogoutHook(tokenStoreProvider, clockProvider);
    }

    @Bean
    @ConditionalOnMissingBean
    public SsoOAuth2LogoutEventListener ssoOAuth2LogoutEventListener() {
        return new SsoOAuth2LogoutEventListener();
    }

    @Bean
    public FilterRegistrationBean<SsoLogoutHintContextFilter> ssoLogoutHintContextFilterRegistration() {
        FilterRegistrationBean<SsoLogoutHintContextFilter> registration =
                new FilterRegistrationBean<>(new SsoLogoutHintContextFilter());
        registration.addUrlPatterns("/oauth2/logout");
        registration.setOrder(Ordered.HIGHEST_PRECEDENCE + 80);
        return registration;
    }

    @Bean
    public FilterRegistrationBean<SsoRefreshTokenAvailabilityFilter> ssoRefreshTokenAvailabilityFilterRegistration(
            SsoAuthRuntimeCache runtimeCache,
            ObjectProvider<OAuth2TokenStore> tokenStoreProvider,
            ObjectProvider<RemoteUserService> remoteUserServiceProvider,
            ObjectProvider<Clock> clockProvider
    ) {
        FilterRegistrationBean<SsoRefreshTokenAvailabilityFilter> registration =
                new FilterRegistrationBean<>(new SsoRefreshTokenAvailabilityFilter(
                        runtimeCache, tokenStoreProvider, remoteUserServiceProvider, clockProvider));
        registration.addUrlPatterns("/oauth2/token");
        registration.setOrder(Ordered.HIGHEST_PRECEDENCE + 90);
        return registration;
    }

    @Bean
    @ConditionalOnMissingBean
    public ExtSsoAuthProdFailFastGuard extSsoAuthProdFailFastGuard(
            SolidExtSsoServerProperties properties,
            Environment environment,
            ListableBeanFactory beanFactory,
            ObjectProvider<OAuth2TokenStore> tokenStoreProvider
    ) {
        return new ExtSsoAuthProdFailFastGuard(properties, environment, beanFactory, tokenStoreProvider);
    }

    /**
     * 仅在类路径存在 {@link RedisMessageListenerContainer} 时装配 Pub/Sub 热同步订阅器。
     */
    @Configuration(proxyBeanMethods = false)
    @ConditionalOnProperty(prefix = "ateng.solid.ext.sso-server", name = "enabled", havingValue = "true")
    @ConditionalOnClass(name = "org.springframework.data.redis.listener.RedisMessageListenerContainer")
    static class RedisRuntimeSyncSubscriptionConfiguration {

        @Bean
        @ConditionalOnMissingBean
        public SsoRuntimeSyncSubscriber ssoRuntimeSyncSubscriber(
                ObjectProvider<RedisMessageListenerContainer> containerProvider,
                SsoAuthRuntimeCache runtimeCache,
                ObjectProvider<OAuth2TokenStore> tokenStoreProvider,
                ObjectProvider<Clock> clockProvider,
                SolidExtSsoServerProperties properties
        ) {
            return new SsoRuntimeSyncSubscriber(
                    containerProvider, runtimeCache, tokenStoreProvider, clockProvider, properties);
        }
    }
}
