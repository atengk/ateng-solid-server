package io.github.atengk.solid.ext.auth.social.auth.guard;

import io.github.atengk.boot.social.config.OidcAppConfig;
import io.github.atengk.boot.social.model.SocialProviderType;
import io.github.atengk.boot.social.properties.AtengSocialProperties;
import io.github.atengk.boot.social.state.InMemorySocialStateStore;
import io.github.atengk.boot.social.state.SocialStateStore;
import io.github.atengk.boot.social.template.SocialAuthTemplate;
import io.github.atengk.solid.ext.auth.social.auth.properties.SolidExtAuthSocialProperties;
import io.github.atengk.solid.ext.auth.social.auth.store.InMemorySocialTicketStore;
import io.github.atengk.solid.ext.auth.social.auth.store.SocialTicketStore;
import io.github.atengk.solid.ext.auth.social.auth.support.ProdProfileSupport;
import io.github.atengk.solid.ext.auth.social.auth.support.SocialRedirectOriginValidator;
import lombok.RequiredArgsConstructor;
import org.springframework.beans.factory.BeanFactoryUtils;
import org.springframework.beans.factory.ListableBeanFactory;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.SmartInitializingSingleton;
import org.springframework.core.env.Environment;
import org.springframework.util.ClassUtils;
import org.springframework.util.CollectionUtils;
import org.springframework.util.StringUtils;

import java.util.List;

/**
 * 生产环境启用 {@code ext-auth-social} 时的启动期 6 项 Fail-Fast 防呆守卫：
 * <ul>
 *   <li>1. 禁止缺少 {@code StringRedisTemplate} 或退化使用单机内存 {@code SocialTicketStore} / {@code SocialStateStore}；</li>
 *   <li>2. 禁止 {@code allowed-redirect-origins} 为空、含 {@code *} 通配符或含非法协议格式；</li>
 *   <li>3. 禁止容器缺失核心 {@code SocialAuthTemplate}（如错漏关闭 {@code ateng.boot.social.enabled}）；</li>
 *   <li>4. 强制启用渠道配齐协议类型、{@code client-id}、{@code client-secret}、企微 {@code agent-id} 与 OIDC 发现/静态端点；</li>
 *   <li>5. 禁止生产环境开启 OIDC 明文 HTTP（{@code allow-insecure-http=true}）；</li>
 *   <li>6. 禁止启用 {@code ignore-check-state=true}、底座会话直签 {@code session.auto-issue=true} 与内置默认控制器。</li>
 * </ul>
 *
 * @author Ateng
 * @since 2026-12-08
 */
@RequiredArgsConstructor
public class ExtAuthSocialProdFailFastGuard implements SmartInitializingSingleton {

    private static final String STRING_REDIS_TEMPLATE_CLASS =
            "org.springframework.data.redis.core.StringRedisTemplate";

    private final SolidExtAuthSocialProperties socialProperties;
    private final Environment environment;
    private final ListableBeanFactory beanFactory;
    private final ObjectProvider<SocialAuthTemplate> socialAuthTemplateProvider;
    private final ObjectProvider<SocialStateStore> socialStateStoreProvider;
    private final ObjectProvider<AtengSocialProperties> atengSocialPropertiesProvider;

    @Override
    public void afterSingletonsInstantiated() {
        validate();
    }

    /**
     * 执行生产环境 6 项硬阻断巡检（非生产或扩展关闭态自动放行）。
     */
    public void validate() {
        if (!socialProperties.isEnabled() || !ProdProfileSupport.isProdProfileActive(environment)) {
            return;
        }

        // 1. 分布式票据与 state 存储硬校验（绝不允许生产退化为单机内存）
        if (!hasStringRedisTemplateBean()) {
            throw new IllegalStateException(
                    "生产环境启用 ext-auth-social 时必须装配 StringRedisTemplate，严禁降级为单机内存存储"
            );
        }
        SocialTicketStore ticketStore = beanFactory.getBeanProvider(SocialTicketStore.class).getIfAvailable();
        if (ticketStore instanceof InMemorySocialTicketStore) {
            throw new IllegalStateException(
                    "生产环境启用 ext-auth-social 时严禁装配单机内存存储 InMemorySocialTicketStore"
            );
        }
        SocialStateStore stateStore = socialStateStoreProvider.getIfAvailable();
        if (stateStore == null || stateStore instanceof InMemorySocialStateStore) {
            throw new IllegalStateException(
                    "生产环境启用 ext-auth-social 时必须装配分布式 Redis SocialStateStore，严禁使用 InMemorySocialStateStore"
            );
        }

        // 2. 动态回调/回跳精确 Origin 白名单强校验
        List<String> allowedOrigins = socialProperties.getAllowedRedirectOrigins();
        if (CollectionUtils.isEmpty(allowedOrigins)) {
            throw new IllegalStateException(
                    "生产环境启用 ext-auth-social 时必须配置非空的 ateng.solid.ext.auth-social.allowed-redirect-origins"
            );
        }
        for (String origin : allowedOrigins) {
            if (!SocialRedirectOriginValidator.isValidOriginEntry(origin)) {
                throw new IllegalStateException(
                        "生产环境 allowed-redirect-origins 严禁为空、含通配符 * 或非 http(s) 地址: " + origin
                );
            }
        }

        // 3. 底层社交 OAuth2 模板强校验
        if (socialAuthTemplateProvider.getIfAvailable() == null) {
            throw new IllegalStateException(
                    "生产环境启用 ext-auth-social 时容器必须装配 SocialAuthTemplate（请确认开启 ateng.boot.social.enabled=true）"
            );
        }

        // 4~6. 底座全局安全禁止项 + 各启用渠道凭据/HTTP/state 硬校验
        validateFoundationGlobalGuards();
        validateEnabledProviders();
    }

    private void validateFoundationGlobalGuards() {
        AtengSocialProperties foundationProps = atengSocialPropertiesProvider.getIfAvailable();
        boolean globalOidcInsecureHttp = (foundationProps != null && foundationProps.getOidc() != null
                && foundationProps.getOidc().isAllowInsecureHttp())
                || Boolean.TRUE.equals(environment.getProperty(
                "ateng.boot.social.oidc.allow-insecure-http", Boolean.class
        ));
        if (globalOidcInsecureHttp) {
            throw new IllegalStateException(
                    "生产环境严禁开启 ateng.boot.social.oidc.allow-insecure-http=true"
            );
        }

        boolean autoIssue = (foundationProps != null && foundationProps.getSession() != null
                && foundationProps.getSession().isAutoIssue())
                || Boolean.TRUE.equals(environment.getProperty(
                "ateng.boot.social.session.auto-issue", Boolean.class
        ));
        if (autoIssue) {
            throw new IllegalStateException(
                    "生产环境严禁开启 ateng.boot.social.session.auto-issue=true（禁止绕过 AuthService 会话体系直签令牌）"
            );
        }

        boolean builtInControllerEnabled = (foundationProps != null && foundationProps.getController() != null
                && foundationProps.getController().isEnabled())
                || Boolean.TRUE.equals(environment.getProperty(
                "ateng.boot.social.controller.enabled", Boolean.class
        ));
        if (builtInControllerEnabled) {
            throw new IllegalStateException(
                    "生产环境严禁开启底座内置默认控制器 ateng.boot.social.controller.enabled=true"
            );
        }
    }

    private void validateEnabledProviders() {
        for (SolidExtAuthSocialProperties.EnabledProviderEntry entry : socialProperties.listEnabledProvidersSorted()) {
            String key = entry.providerKey();
            SolidExtAuthSocialProperties.ProviderItem item = entry.config();
            SocialProviderType type = resolveSupportedType(key, item.getProvider());

            if (!StringUtils.hasText(item.getClientId()) || !StringUtils.hasText(item.getClientSecret())) {
                throw new IllegalStateException(
                        "生产环境启用社交渠道 [" + key + "] 时必须配置非空 client-id 与 client-secret"
                );
            }
            if (item.isIgnoreCheckState()) {
                throw new IllegalStateException(
                        "生产环境社交渠道 [" + key + "] 严禁开启 ignore-check-state=true"
                );
            }
            if (type == SocialProviderType.WECOM
                    && (item.getWecom() == null || !StringUtils.hasText(item.getWecom().getAgentId()))) {
                throw new IllegalStateException(
                        "生产环境启用企业微信渠道 [" + key + "] 时必须配置非空的 wecom.agent-id"
                );
            }
            if (type == SocialProviderType.OIDC) {
                OidcAppConfig oidc = item.getOidc();
                if (oidc == null) {
                    throw new IllegalStateException(
                            "生产环境启用 OIDC 渠道 [" + key + "] 时必须配置 oidc.issuer-uri 或完整静态四端点"
                    );
                }
                if (Boolean.TRUE.equals(oidc.getAllowInsecureHttp())) {
                    throw new IllegalStateException(
                            "生产环境 OIDC 渠道 [" + key + "] 严禁开启 oidc.allow-insecure-http=true"
                    );
                }
                boolean hasIssuer = StringUtils.hasText(oidc.getIssuerUri());
                boolean hasStaticEndpoints = StringUtils.hasText(oidc.getAuthorizationUri())
                        && StringUtils.hasText(oidc.getTokenUri())
                        && StringUtils.hasText(oidc.getUserInfoUri())
                        && StringUtils.hasText(oidc.getJwksUri());
                if (!hasIssuer && !hasStaticEndpoints) {
                    throw new IllegalStateException(
                            "生产环境启用 OIDC 渠道 [" + key + "] 时必须配置 oidc.issuer-uri 或同时配齐 authorization-uri/token-uri/user-info-uri/jwks-uri"
                    );
                }
            }
        }
    }

    private static SocialProviderType resolveSupportedType(String key, String rawProvider) {
        if (!StringUtils.hasText(rawProvider)) {
            throw new IllegalStateException("生产环境启用社交渠道 [" + key + "] 时必须配置 provider");
        }
        String normalized = SocialProviderType.normalize(rawProvider);
        for (SocialProviderType type : SocialProviderType.values()) {
            if (type.getCode().equalsIgnoreCase(normalized)) {
                return type;
            }
        }
        throw new IllegalStateException("生产环境社交渠道 [" + key + "] 配置了不支持的 provider: " + rawProvider);
    }

    private boolean hasStringRedisTemplateBean() {
        ClassLoader classLoader = ExtAuthSocialProdFailFastGuard.class.getClassLoader();
        if (!ClassUtils.isPresent(STRING_REDIS_TEMPLATE_CLASS, classLoader)) {
            return false;
        }
        try {
            Class<?> redisTemplateClass = ClassUtils.forName(STRING_REDIS_TEMPLATE_CLASS, classLoader);
            return BeanFactoryUtils.beanNamesForTypeIncludingAncestors(
                    beanFactory, redisTemplateClass, false, false
            ).length > 0;
        } catch (ClassNotFoundException | LinkageError ex) {
            return false;
        }
    }
}
