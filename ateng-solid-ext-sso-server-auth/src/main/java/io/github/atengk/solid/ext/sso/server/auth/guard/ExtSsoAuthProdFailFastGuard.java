package io.github.atengk.solid.ext.sso.server.auth.guard;

import io.github.atengk.boot.oauth2.server.spi.OAuth2TokenStore;
import io.github.atengk.boot.oauth2.server.store.InMemoryOAuth2TokenStore;
import io.github.atengk.solid.ext.sso.server.api.properties.SolidExtSsoServerProperties;
import io.github.atengk.solid.ext.sso.server.api.result.ExtSsoServerResultCode;
import lombok.RequiredArgsConstructor;
import org.springframework.beans.factory.BeanFactoryUtils;
import org.springframework.beans.factory.ListableBeanFactory;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.SmartInitializingSingleton;
import org.springframework.core.env.Environment;
import org.springframework.util.ClassUtils;
import org.springframework.util.StringUtils;

import java.util.Locale;

/**
 * 生产环境启用 {@code ext-sso-server-auth} 启动期 Fail-Fast 安全前置守卫。
 *
 * @author Ateng
 * @since 2026-12-15
 */
@RequiredArgsConstructor
public class ExtSsoAuthProdFailFastGuard implements SmartInitializingSingleton {

    private static final String STRING_REDIS_TEMPLATE_CLASS =
            "org.springframework.data.redis.core.StringRedisTemplate";
    private static final String AUTO_GEN_DEV_KEY_PROPERTY = "ateng.boot.oauth2.server.jwk.auto-generate-dev-key";

    private final SolidExtSsoServerProperties properties;
    private final Environment environment;
    private final ListableBeanFactory beanFactory;
    private final ObjectProvider<OAuth2TokenStore> tokenStoreProvider;

    @Override
    public void afterSingletonsInstantiated() {
        validate();
    }

    /**
     * 在扩展开启态立即校验受控自定义 Scheme 白名单合法性，并在生产 Profile 下执行认证侧安全前置检查；
     * 任意失败立即抛出携带 {@code [122020]} 的异常。
     */
    public void validate() {
        if (properties == null || !properties.isEnabled()) {
            return;
        }
        // 全环境启用态立即 Fail-Fast 校验 allowed-custom-schemes（RFC 3986 语法 + 23 项高危协议黑名单）
        properties.resolveNormalizedAllowedCustomSchemes();
        if (!isProdProfileActive(environment)) {
            return;
        }
        // 1. 必须装配 StringRedisTemplate
        if (!hasBeanOfType(STRING_REDIS_TEMPLATE_CLASS)) {
            throw failFast("生产环境启用 ext-sso-server-auth 必须装配 StringRedisTemplate");
        }
        // 2. 令牌存储严禁回落内存兜底实现
        OAuth2TokenStore tokenStore = tokenStoreProvider.getIfAvailable();
        if (tokenStore == null || tokenStore instanceof InMemoryOAuth2TokenStore) {
            throw failFast("生产环境禁止使用 InMemoryOAuth2TokenStore，必须启用 Redis OAuth2 存储");
        }
        // 3. issuer 必填且强制 https://
        String issuer = properties.resolveTrimmedIssuer();
        if (!StringUtils.hasText(issuer) || !issuer.toLowerCase(Locale.ROOT).startsWith("https://")) {
            throw failFast("生产环境必须显式配置 https:// 协议头的 ateng.solid.ext.sso-server.issuer");
        }
        // 4. admin-frontend-origin 必填且强制 https://
        String adminOrigin = properties.getAdminFrontendOrigin();
        if (!StringUtils.hasText(adminOrigin)
                || !adminOrigin.trim().toLowerCase(Locale.ROOT).startsWith("https://")) {
            throw failFast("生产环境必须显式配置 https:// 协议头的 ateng.solid.ext.sso-server.admin-frontend-origin");
        }
        // 5. 严禁开启本地 HTTP 回调放行
        if (properties.isAllowInsecureHttpRedirect()) {
            throw failFast("生产环境禁止开启 ateng.solid.ext.sso-server.allow-insecure-http-redirect=true");
        }
        // 6. 严禁开启底座内存临时 JWK 自动生成
        boolean autoGenDevKey = environment != null
                && Boolean.TRUE.equals(environment.getProperty(AUTO_GEN_DEV_KEY_PROPERTY, Boolean.class));
        if (autoGenDevKey) {
            throw failFast("生产环境禁止开启 " + AUTO_GEN_DEV_KEY_PROPERTY + "=true");
        }
    }

    private boolean hasBeanOfType(String className) {
        ClassLoader classLoader = beanFactory != null
                ? beanFactory.getClass().getClassLoader()
                : getClass().getClassLoader();
        if (!ClassUtils.isPresent(className, classLoader) || beanFactory == null) {
            return false;
        }
        try {
            Class<?> targetClass = ClassUtils.forName(className, classLoader);
            return BeanFactoryUtils.beanNamesForTypeIncludingAncestors(beanFactory, targetClass).length > 0;
        } catch (ClassNotFoundException ex) {
            return false;
        }
    }

    private static boolean isProdProfileActive(Environment env) {
        if (env == null) {
            return false;
        }
        for (String profile : env.getActiveProfiles()) {
            if (!StringUtils.hasText(profile)) {
                continue;
            }
            String lower = profile.trim().toLowerCase(Locale.ROOT);
            if ("prod".equals(lower)
                    || "production".equals(lower)
                    || lower.startsWith("prod-")
                    || lower.startsWith("prod_")) {
                return true;
            }
        }
        return false;
    }

    private static IllegalStateException failFast(String reason) {
        return new IllegalStateException("[" + ExtSsoServerResultCode.PROD_SECURITY_CONFIG_INVALID.getCode() + "] " + reason);
    }
}
