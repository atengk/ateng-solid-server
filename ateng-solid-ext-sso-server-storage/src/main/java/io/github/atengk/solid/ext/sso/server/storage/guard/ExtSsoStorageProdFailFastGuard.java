package io.github.atengk.solid.ext.sso.server.storage.guard;

import io.github.atengk.boot.mybatisplus.properties.MybatisPlusProperties;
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

import java.nio.charset.StandardCharsets;
import java.util.Base64;
import java.util.Locale;

/**
 * 生产环境启用 {@code ext-sso-server-storage} 启动期 6 项 Fail-Fast 安全前置守卫。
 *
 * @author Ateng
 * @since 2026-12-15
 */
@RequiredArgsConstructor
public class ExtSsoStorageProdFailFastGuard implements SmartInitializingSingleton {

    private static final String STRING_REDIS_TEMPLATE_CLASS =
            "org.springframework.data.redis.core.StringRedisTemplate";
    private static final String REDISSON_CLIENT_CLASS = "org.redisson.api.RedissonClient";
    private static final String CRYPTO_SECRET_KEY_PROPERTY = "ateng.boot.mybatis-plus.crypto.secret-key";
    private static final String AUTO_GEN_DEV_KEY_PROPERTY = "ateng.boot.oauth2.server.jwk.auto-generate-dev-key";

    private final SolidExtSsoServerProperties properties;
    private final Environment environment;
    private final ListableBeanFactory beanFactory;
    private final ObjectProvider<MybatisPlusProperties> mybatisPlusPropertiesProvider;

    @Override
    public void afterSingletonsInstantiated() {
        validate();
    }

    /**
     * 在扩展开启态立即校验受控自定义 Scheme 白名单合法性，并在生产 Profile 下执行全部生产安全前置检查；
     * 任意失败立即抛出携带 {@code [122020]} 错误码的异常。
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
        // 1. 必须具备 StringRedisTemplate 与 RedissonClient
        if (!hasBeanOfType(STRING_REDIS_TEMPLATE_CLASS) || !hasBeanOfType(REDISSON_CLIENT_CLASS)) {
            throw failFast("生产环境启用 ext-sso-server 必须装配 StringRedisTemplate 与 RedissonClient");
        }
        // 2. 必须配置合法 @FieldEncrypt 加密主密钥
        validateProductionCryptoSecretKey(resolveCryptoSecretKey());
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

    private String resolveCryptoSecretKey() {
        MybatisPlusProperties mpProps = mybatisPlusPropertiesProvider.getIfAvailable();
        if (mpProps != null && mpProps.getCrypto() != null && StringUtils.hasText(mpProps.getCrypto().getSecretKey())) {
            return mpProps.getCrypto().getSecretKey();
        }
        return environment != null ? environment.getProperty(CRYPTO_SECRET_KEY_PROPERTY) : null;
    }

    private static void validateProductionCryptoSecretKey(String rawKey) {
        if (!StringUtils.hasText(rawKey)) {
            throw failFast("生产环境必须配置有效的 " + CRYPTO_SECRET_KEY_PROPERTY);
        }
        String trimmed = rawKey.trim();
        String upper = trimmed.toUpperCase(Locale.ROOT);
        if (trimmed.contains("${")
                || upper.startsWith("YOUR_")
                || upper.contains("CHANGE_ME")
                || upper.contains("PLACEHOLDER")) {
            throw failFast("生产环境禁止使用占位符作为 " + CRYPTO_SECRET_KEY_PROPERTY);
        }
        int utf8Len = trimmed.getBytes(StandardCharsets.UTF_8).length;
        if (utf8Len == 16 || utf8Len == 24 || utf8Len == 32) {
            return;
        }
        try {
            byte[] decoded = Base64.getDecoder().decode(trimmed);
            if (decoded.length == 16 || decoded.length == 24 || decoded.length == 32) {
                return;
            }
        } catch (IllegalArgumentException ignored) {
            // 非 Base64 格式，继续抛出密钥长度非法异常
        }
        throw failFast("生产环境 " + CRYPTO_SECRET_KEY_PROPERTY + " 必须为 16 / 24 / 32 字节");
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
