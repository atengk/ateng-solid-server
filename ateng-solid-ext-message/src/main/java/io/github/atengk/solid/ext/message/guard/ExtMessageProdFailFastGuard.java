package io.github.atengk.solid.ext.message.guard;

import io.github.atengk.boot.mybatisplus.properties.MybatisPlusProperties;
import io.github.atengk.solid.ext.message.properties.SolidExtMessageProperties;
import io.github.atengk.solid.ext.message.support.MessageWebhookSecurityGuard;
import lombok.RequiredArgsConstructor;
import org.springframework.beans.factory.BeanFactoryUtils;
import org.springframework.beans.factory.ListableBeanFactory;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.SmartInitializingSingleton;
import org.springframework.boot.context.properties.bind.Binder;
import org.springframework.core.env.Environment;
import org.springframework.util.ClassUtils;
import org.springframework.util.StringUtils;

import java.nio.charset.StandardCharsets;
import java.util.Base64;
import java.util.List;
import java.util.Locale;

/**
 * 生产环境启用 {@code ext-message} 扩展启动期 Fail-Fast 防呆守卫。
 * <p>
 * 当 {@code ateng.solid.ext.message.enabled=true} 且处于 {@code prod}/{@code production}/{@code prod-*}/{@code prod_*}
 * Profile 时，强硬校验下列 4 项安全不变量，任一项失守立即抛出 {@link IllegalStateException} 中止应用启动：
 * 1. 容器必须装配分布式 {@code StringRedisTemplate} Bean；
 * 2. {@code ateng.boot.mybatis-plus.crypto.secret-key} 必须非空、非占位符且满足 16/24/32 字节 AES 密钥长度；
 * 3. {@code ateng.boot.sms.sandbox.enabled}、{@code ateng.boot.sms.sandbox.log-only}、{@code ateng.boot.sms.allow-mock-in-prod}、
 *    {@code ateng.boot.mail.sandbox.enabled}、{@code ateng.boot.mail.sandbox.log-only} 必须全部为 {@code false}；
 * 4. {@code ateng.solid.ext.message.allow-private-webhook-in-non-prod} 必须为 {@code false}。
 * </p>
 *
 * @author Ateng
 * @since 2026-12-13
 */
@RequiredArgsConstructor
public class ExtMessageProdFailFastGuard implements SmartInitializingSingleton {

    private static final String STRING_REDIS_TEMPLATE_CLASS =
            "org.springframework.data.redis.core.StringRedisTemplate";
    private static final String CRYPTO_SECRET_KEY_PROPERTY =
            "ateng.boot.mybatis-plus.crypto.secret-key";

    private static final List<String> FORBIDDEN_PROD_SANDBOX_FLAGS = List.of(
            "ateng.boot.sms.sandbox.enabled",
            "ateng.boot.sms.sandbox.log-only",
            "ateng.boot.sms.allow-mock-in-prod",
            "ateng.boot.mail.sandbox.enabled",
            "ateng.boot.mail.sandbox.log-only"
    );

    private final SolidExtMessageProperties messageProperties;
    private final Environment environment;
    private final ListableBeanFactory beanFactory;
    private final ObjectProvider<MybatisPlusProperties> mybatisPlusPropertiesProvider;

    @Override
    public void afterSingletonsInstantiated() {
        validate();
    }

    /**
     * 执行生产环境消息中心安全基线硬阻断巡检（非生产 Profile 或扩展关闭态直接放行）。
     */
    public void validate() {
        if (!messageProperties.isEnabled() || !MessageWebhookSecurityGuard.isProductionProfile(environment)) {
            return;
        }

        // 1. 分布式 Redis Bean 存在性校验（确保限流器、日预算与清理锁不退化为单机内存模式）
        if (!hasStringRedisTemplateBean()) {
            throw new IllegalStateException(
                    "生产环境启用 ext-message 时必须装配 StringRedisTemplate，严禁单机内存限流与无锁并发清理"
            );
        }

        // 2. StrictEncryptTypeHandler 字段加密主密钥强校验（防空、防占位符、防非法密钥长度）
        validateProductionCryptoSecretKey(resolveCryptoSecretKey());

        // 3. 严禁生产环境开启任何短信/邮件沙箱静默日志模式或 Mock 放行开关
        if (environment != null) {
            Binder binder = Binder.get(environment);
            for (String propertyKey : FORBIDDEN_PROD_SANDBOX_FLAGS) {
                boolean flagEnabled = Boolean.TRUE.equals(
                        binder.bind(propertyKey, Boolean.class).orElse(Boolean.FALSE));
                if (flagEnabled) {
                    throw new IllegalStateException(
                            "生产环境严禁开启沙箱或 Mock 开关: " + propertyKey + "=true"
                    );
                }
            }
        }

        // 4. 严禁生产环境开启非生产私网/HTTP Webhook 调试放行开关
        if (messageProperties.isAllowPrivateWebhookInNonProd()) {
            throw new IllegalStateException(
                    "生产环境严禁开启 ateng.solid.ext.message.allow-private-webhook-in-non-prod=true"
            );
        }
    }

    private String resolveCryptoSecretKey() {
        MybatisPlusProperties mpProps = mybatisPlusPropertiesProvider != null
                ? mybatisPlusPropertiesProvider.getIfAvailable()
                : null;
        if (mpProps != null && mpProps.getCrypto() != null && StringUtils.hasText(mpProps.getCrypto().getSecretKey())) {
            return mpProps.getCrypto().getSecretKey();
        }
        if (environment == null) {
            return null;
        }
        try {
            return environment.getProperty(CRYPTO_SECRET_KEY_PROPERTY);
        } catch (IllegalArgumentException ex) {
            throw new IllegalStateException(
                    "生产环境禁止使用未解析占位符作为 " + CRYPTO_SECRET_KEY_PROPERTY,
                    ex
            );
        }
    }

    private static void validateProductionCryptoSecretKey(String rawKey) {
        if (!StringUtils.hasText(rawKey)) {
            throw new IllegalStateException(
                    "生产环境启用 ext-message 时必须配置有效的 " + CRYPTO_SECRET_KEY_PROPERTY
            );
        }
        String trimmed = rawKey.trim();
        String upper = trimmed.toUpperCase(Locale.ROOT);
        if (trimmed.contains("${")
                || upper.startsWith("YOUR_")
                || upper.contains("CHANGE_ME")
                || upper.contains("PLACEHOLDER")) {
            throw new IllegalStateException(
                    "生产环境禁止使用未解析占位符作为 " + CRYPTO_SECRET_KEY_PROPERTY
            );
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
            // 非 Base64 格式，继续抛出长度异常
        }
        throw new IllegalStateException(
                "生产环境 " + CRYPTO_SECRET_KEY_PROPERTY + " 必须为 16 / 24 / 32 字节（原文或 Base64 编码）"
        );
    }

    private boolean hasStringRedisTemplateBean() {
        ClassLoader classLoader = beanFactory != null
                ? beanFactory.getClass().getClassLoader()
                : getClass().getClassLoader();
        if (!ClassUtils.isPresent(STRING_REDIS_TEMPLATE_CLASS, classLoader) || beanFactory == null) {
            return false;
        }
        try {
            Class<?> redisClass = ClassUtils.forName(STRING_REDIS_TEMPLATE_CLASS, classLoader);
            return BeanFactoryUtils.beanNamesForTypeIncludingAncestors(beanFactory, redisClass).length > 0;
        } catch (ClassNotFoundException ex) {
            return false;
        }
    }
}
