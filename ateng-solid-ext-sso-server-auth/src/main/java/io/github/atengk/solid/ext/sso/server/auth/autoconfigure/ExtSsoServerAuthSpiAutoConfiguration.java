package io.github.atengk.solid.ext.sso.server.auth.autoconfigure;

import io.github.atengk.boot.oauth2.server.properties.OAuth2ServerProperties;
import io.github.atengk.boot.oauth2.server.spi.OAuth2ClientLoader;
import io.github.atengk.boot.oauth2.server.spi.OAuth2ConsentStore;
import io.github.atengk.boot.oauth2.server.spi.OAuth2JwkSetProvider;
import io.github.atengk.boot.oauth2.server.spi.OAuth2JwsSigner;
import io.github.atengk.boot.oauth2.server.spi.OAuth2SubjectResolver;
import io.github.atengk.boot.oauth2.server.spi.OAuth2TokenStore;
import io.github.atengk.boot.oauth2.server.spi.OAuth2UserClaimsProvider;
import io.github.atengk.solid.common.properties.SolidTenantProperties;
import io.github.atengk.solid.common.spi.extension.SolidExtensionDescriptor;
import io.github.atengk.solid.ext.sso.server.api.properties.SolidExtSsoServerProperties;
import io.github.atengk.solid.ext.sso.server.api.service.RemoteSsoServerRuntimeService;
import io.github.atengk.solid.ext.sso.server.auth.cache.SsoAuthRuntimeCache;
import io.github.atengk.solid.ext.sso.server.auth.spi.SolidSsoClientLoader;
import io.github.atengk.solid.ext.sso.server.auth.spi.SolidSsoConsentStore;
import io.github.atengk.solid.ext.sso.server.auth.spi.SolidSsoJwkSetProvider;
import io.github.atengk.solid.ext.sso.server.auth.spi.SolidSsoJwsSigner;
import io.github.atengk.solid.ext.sso.server.auth.spi.SolidSsoSubjectResolver;
import io.github.atengk.solid.ext.sso.server.auth.spi.SolidSsoUserClaimsProvider;
import io.github.atengk.solid.system.api.service.RemoteUserService;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.data.redis.core.StringRedisTemplate;

import java.time.Clock;

/**
 * {@code ext-sso-server-auth} 前置 SPI 抢占自动装配：
 * 严格早于 {@code AtengOAuth2ServerAutoConfiguration} 注册全部 6 项零私钥 OAuth2 SPI 实现与扩展描述符，
 * 确保底座默认的内存/本地 JWK/Sa-Token 兜底 Bean 自动退避。
 *
 * @author Ateng
 * @since 2026-12-15
 */
@AutoConfiguration(
        beforeName = {
                "io.github.atengk.boot.oauth2.server.autoconfigure.AtengOAuth2ServerAutoConfiguration",
                "io.github.atengk.solid.ext.sso.server.storage.autoconfigure.ExtSsoServerStorageAutoConfiguration"
        },
        afterName = {
                "org.springframework.boot.autoconfigure.data.redis.RedisAutoConfiguration",
                "io.github.atengk.boot.redis.autoconfigure.AtengRedisAutoConfiguration"
        }
)
@ConditionalOnProperty(prefix = "ateng.solid.ext.sso-server", name = "enabled", havingValue = "true")
@EnableConfigurationProperties(SolidExtSsoServerProperties.class)
public class ExtSsoServerAuthSpiAutoConfiguration {

    /**
     * 扩展唯一标识
     */
    public static final String EXTENSION_ID = "sso-server";

    /**
     * 注册统一身份源扩展能力描述符（不按租户套餐门控，确保零菜单员工仍可访问同意页与个人撤权）。
     *
     * @return 扩展描述符
     */
    @Bean
    @ConditionalOnMissingBean(name = "extSsoServerDescriptor")
    public SolidExtensionDescriptor extSsoServerDescriptor() {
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
     * 注册零私钥运行时短缓存与远程契约定位器。
     *
     * @param runtimeServiceProvider 远程运行时服务提供者
     * @param redisTemplateProvider  可选 Redis 字符串模板提供者
     * @param properties             统一身份源配置属性
     * @return 短缓存组件
     */
    @Bean
    @ConditionalOnMissingBean
    public SsoAuthRuntimeCache ssoAuthRuntimeCache(
            ObjectProvider<RemoteSsoServerRuntimeService> runtimeServiceProvider,
            ObjectProvider<StringRedisTemplate> redisTemplateProvider,
            SolidExtSsoServerProperties properties
    ) {
        return new SsoAuthRuntimeCache(runtimeServiceProvider, redisTemplateProvider, properties);
    }

    @Bean
    @ConditionalOnMissingBean(OAuth2ClientLoader.class)
    public OAuth2ClientLoader solidSsoClientLoader(SsoAuthRuntimeCache runtimeCache) {
        return new SolidSsoClientLoader(runtimeCache);
    }

    @Bean
    @ConditionalOnMissingBean(OAuth2JwsSigner.class)
    public OAuth2JwsSigner solidSsoJwsSigner(SsoAuthRuntimeCache runtimeCache) {
        return new SolidSsoJwsSigner(runtimeCache);
    }

    @Bean
    @ConditionalOnMissingBean(OAuth2JwkSetProvider.class)
    public OAuth2JwkSetProvider solidSsoJwkSetProvider(SsoAuthRuntimeCache runtimeCache) {
        return new SolidSsoJwkSetProvider(runtimeCache);
    }

    @Bean
    @ConditionalOnMissingBean(OAuth2ConsentStore.class)
    public OAuth2ConsentStore solidSsoConsentStore(SsoAuthRuntimeCache runtimeCache) {
        return new SolidSsoConsentStore(runtimeCache);
    }

    @Bean
    @ConditionalOnMissingBean(OAuth2SubjectResolver.class)
    public OAuth2SubjectResolver solidSsoSubjectResolver(
            ObjectProvider<OAuth2ServerProperties> oauth2PropertiesProvider,
            ObjectProvider<SolidTenantProperties> tenantPropertiesProvider
    ) {
        return new SolidSsoSubjectResolver(oauth2PropertiesProvider, tenantPropertiesProvider);
    }

    @Bean
    @ConditionalOnMissingBean(OAuth2UserClaimsProvider.class)
    public OAuth2UserClaimsProvider solidSsoUserClaimsProvider(
            ObjectProvider<RemoteUserService> remoteUserServiceProvider,
            ObjectProvider<OAuth2TokenStore> tokenStoreProvider,
            ObjectProvider<Clock> clockProvider
    ) {
        return new SolidSsoUserClaimsProvider(remoteUserServiceProvider, tokenStoreProvider, clockProvider);
    }
}
