package io.github.atengk.solid.ext.member.storage.guard;

import io.github.atengk.boot.mybatisplus.properties.MybatisPlusProperties;
import io.github.atengk.solid.ext.member.api.properties.SolidExtMemberProperties;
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
 * 生产环境启用 {@code ext-member-storage} 启动期 Fail-Fast 安全守卫：
 * 强校 MyBatis-Plus 字段加密主密钥（非空、非占位符且 16/24/32 字节）与 {@code StringRedisTemplate} 已装配。
 *
 * @author Ateng
 * @since 2026-12-24
 */
@RequiredArgsConstructor
public class ExtMemberStorageProdFailFastGuard implements SmartInitializingSingleton {

    private static final String STRING_REDIS_TEMPLATE_CLASS =
            "org.springframework.data.redis.core.StringRedisTemplate";
    private static final String CRYPTO_SECRET_KEY_PROPERTY = "ateng.boot.mybatis-plus.crypto.secret-key";

    private final SolidExtMemberProperties properties;
    private final Environment environment;
    private final ListableBeanFactory beanFactory;
    private final ObjectProvider<MybatisPlusProperties> mybatisPlusPropertiesProvider;

    @Override
    public void afterSingletonsInstantiated() {
        validate();
    }

    /**
     * 在生产 Profile 且扩展启用态执行加密主密钥与分布式 Redis 强校验，失败立即阻断启动。
     */
    public void validate() {
        if (properties == null || !properties.isEnabled() || !isProdProfileActive(environment)) {
            return;
        }
        validateProductionCryptoSecretKey(resolveCryptoSecretKey());
        if (!hasBeanOfType(STRING_REDIS_TEMPLATE_CLASS)) {
            throw new IllegalStateException("生产环境启用 ext-member-storage 必须装配 StringRedisTemplate");
        }
    }

    private String resolveCryptoSecretKey() {
        MybatisPlusProperties mpProps = mybatisPlusPropertiesProvider != null
                ? mybatisPlusPropertiesProvider.getIfAvailable()
                : null;
        if (mpProps != null && mpProps.getCrypto() != null && StringUtils.hasText(mpProps.getCrypto().getSecretKey())) {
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
            // 非 Base64 格式，继续抛出密钥长度非法异常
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
}
