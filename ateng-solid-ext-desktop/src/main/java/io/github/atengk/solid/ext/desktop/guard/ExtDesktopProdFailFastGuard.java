package io.github.atengk.solid.ext.desktop.guard;

import io.github.atengk.boot.mybatisplus.properties.MybatisPlusProperties;
import io.github.atengk.solid.ext.desktop.properties.SolidExtDesktopProperties;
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
 * 跨平台桌面端扩展（{@code ext-desktop}）生产环境启动期 Fail-Fast 安全守卫。
 * <p>
 * 仅在扩展启用且激活生产 Profile 时强制校验三项安全基线：
 * 禁止明文 HTTP 安装包地址开关、强制有效字段加密主密钥（供 {@code device_secret_enc} 落库）
 * 以及强制装配 {@code StringRedisTemplate}（供多副本防重放 {@code nonce} 共享）。
 * </p>
 *
 * @author Ateng
 * @since 2026-12-30
 */
@RequiredArgsConstructor
public class ExtDesktopProdFailFastGuard implements SmartInitializingSingleton {

    private static final String CRYPTO_SECRET_KEY_PROPERTY = "ateng.boot.mybatis-plus.crypto.secret-key";
    private static final String STRING_REDIS_TEMPLATE_CLASS =
            "org.springframework.data.redis.core.StringRedisTemplate";

    private final SolidExtDesktopProperties properties;
    private final Environment environment;
    private final ListableBeanFactory beanFactory;
    private final ObjectProvider<MybatisPlusProperties> mybatisPlusPropertiesProvider;

    @Override
    public void afterSingletonsInstantiated() {
        validate();
    }

    /**
     * 执行启动期生产安全基线校验，任意一项不达标时立即抛出 {@link IllegalStateException} 阻断启动。
     */
    public void validate() {
        if (properties == null || !properties.isEnabled()) {
            return;
        }
        if (!isProdProfileActive(environment)) {
            return;
        }
        if (properties.isAllowHttpDownloadUrl()) {
            throw new IllegalStateException(
                    "生产环境启用 ext-desktop 严禁开启 allow-http-download-url"
            );
        }
        validateProductionCryptoSecretKey(resolveCryptoSecretKey());
        if (!hasBeanOfType(STRING_REDIS_TEMPLATE_CLASS)) {
            throw new IllegalStateException("生产环境启用 ext-desktop 必须装配 StringRedisTemplate");
        }
    }

    private String resolveCryptoSecretKey() {
        MybatisPlusProperties mpProps = mybatisPlusPropertiesProvider != null
                ? mybatisPlusPropertiesProvider.getIfAvailable()
                : null;
        if (mpProps != null
                && mpProps.getCrypto() != null
                && StringUtils.hasText(mpProps.getCrypto().getSecretKey())) {
            return mpProps.getCrypto().getSecretKey();
        }
        return environment != null ? environment.getProperty(CRYPTO_SECRET_KEY_PROPERTY) : null;
    }

    private static void validateProductionCryptoSecretKey(String rawKey) {
        if (!StringUtils.hasText(rawKey)) {
            throw new IllegalStateException("生产环境必须配置有效的 " + CRYPTO_SECRET_KEY_PROPERTY);
        }
        String trimmed = rawKey.trim();
        String upper = trimmed.toUpperCase(Locale.ROOT);
        if (trimmed.contains("${")
                || upper.startsWith("YOUR_")
                || upper.contains("CHANGE_ME")
                || upper.contains("PLACEHOLDER")) {
            throw new IllegalStateException("生产环境禁止使用占位符作为 " + CRYPTO_SECRET_KEY_PROPERTY);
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
            // 非 Base64 格式继续走下方统一非法异常
        }
        throw new IllegalStateException("生产环境 " + CRYPTO_SECRET_KEY_PROPERTY + " 必须为 16 / 24 / 32 字节");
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

    /**
     * 判定当前环境是否激活生产 Profile（兼容 {@code prod} / {@code production} / {@code prod-*} / {@code prod_*}）。
     *
     * @param env Spring 环境对象
     * @return 激活生产 Profile 返回 {@code true}
     */
    public static boolean isProdProfileActive(Environment env) {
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
}
