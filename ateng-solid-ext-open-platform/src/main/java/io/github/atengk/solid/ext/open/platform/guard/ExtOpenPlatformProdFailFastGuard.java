package io.github.atengk.solid.ext.open.platform.guard;

import io.github.atengk.boot.mybatisplus.properties.MybatisPlusProperties;
import io.github.atengk.boot.web.idempotent.store.IdempotentKeyStore;
import io.github.atengk.boot.web.idempotent.store.RedisIdempotentKeyStore;
import io.github.atengk.boot.web.idempotent.store.RedissonIdempotentKeyStore;
import io.github.atengk.boot.web.ratelimit.store.RateLimiterStore;
import io.github.atengk.boot.web.ratelimit.store.RedisRateLimiterStore;
import io.github.atengk.boot.web.ratelimit.store.RedissonRateLimiterStore;
import io.github.atengk.boot.webhook.properties.WebhookProperties;
import io.github.atengk.solid.ext.open.platform.properties.SolidExtOpenPlatformProperties;
import lombok.RequiredArgsConstructor;
import org.springframework.beans.factory.BeanFactoryUtils;
import org.springframework.beans.factory.ListableBeanFactory;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.SmartInitializingSingleton;
import org.springframework.core.env.Environment;
import org.springframework.util.CollectionUtils;
import org.springframework.util.ClassUtils;
import org.springframework.util.StringUtils;

import java.nio.charset.StandardCharsets;
import java.util.Base64;
import java.util.List;
import java.util.Locale;

/**
 * 生产环境启用 {@code ext-open-platform} 扩展启动期 Fail-Fast 防呆守卫。
 * <p>
 * 当 {@code ateng.solid.ext.open-platform.enabled=true} 且激活 {@code prod}/{@code production}/{@code prod-*}/{@code prod_*}
 * Profile 时，强硬校验下列 4 项安全不变量，任一项失守即抛 {@link IllegalStateException} 中止启动：
 * 1. 容器必须装配分布式 {@code StringRedisTemplate}、Redis/Redisson 限流存储及分布式防重放存储（禁退化为单机内存）；
 * 2. {@code ateng.boot.mybatis-plus.crypto.secret-key} 必须非空、非占位符且满足 16/24/32 字节合法 AES 密钥长度；
 * 3. {@code ateng.boot.webhook.security.require-https=true} 且 {@code block-private-addresses=true}；
 * 4. {@code http-allowed-hosts} 与 {@code private-address-allowed-hosts} 必须全部为空集合。
 * </p>
 *
 * @author Ateng
 * @since 2026-12-12
 */
@RequiredArgsConstructor
public class ExtOpenPlatformProdFailFastGuard implements SmartInitializingSingleton {

    private static final String STRING_REDIS_TEMPLATE_CLASS =
            "org.springframework.data.redis.core.StringRedisTemplate";
    private static final String CRYPTO_SECRET_KEY_PROPERTY =
            "ateng.boot.mybatis-plus.crypto.secret-key";

    private final SolidExtOpenPlatformProperties openPlatformProperties;
    private final Environment environment;
    private final ListableBeanFactory beanFactory;
    private final ObjectProvider<RateLimiterStore> rateLimiterStoreProvider;
    private final ObjectProvider<IdempotentKeyStore> idempotentKeyStoreProvider;
    private final ObjectProvider<WebhookProperties> webhookPropertiesProvider;
    private final ObjectProvider<MybatisPlusProperties> mybatisPlusPropertiesProvider;

    @Override
    public void afterSingletonsInstantiated() {
        validate();
    }

    /**
     * 执行生产环境开放平台与 Webhook 安全基线硬阻断巡检（非生产或关闭态自动放行）。
     */
    public void validate() {
        if (!openPlatformProperties.isEnabled() || !isProdProfileActive(environment)) {
            return;
        }

        // 1. 分布式 Redis、分布式限流器与分布式 Nonce 防重放校验（严禁 prod 降级内存）
        if (!hasStringRedisTemplateBean()) {
            throw new IllegalStateException(
                    "生产环境启用 ext-open-platform 时必须装配 StringRedisTemplate，严禁退化为单机内存限流与防重放"
            );
        }
        RateLimiterStore rateLimiterStore = rateLimiterStoreProvider.getIfAvailable();
        if (!(rateLimiterStore instanceof RedisRateLimiterStore)
                && !(rateLimiterStore instanceof RedissonRateLimiterStore)) {
            throw new IllegalStateException(
                    "生产环境启用 ext-open-platform 时 RateLimiterStore 必须为分布式 Redis/Redisson 实现，严禁单机内存限流"
            );
        }
        IdempotentKeyStore idempotentKeyStore = idempotentKeyStoreProvider.getIfAvailable();
        if (!(idempotentKeyStore instanceof RedisIdempotentKeyStore)
                && !(idempotentKeyStore instanceof RedissonIdempotentKeyStore)) {
            throw new IllegalStateException(
                    "生产环境启用 ext-open-platform 时 IdempotentKeyStore 必须为分布式 Redis/Redisson 实现，严禁单机内存 Nonce 防重放"
            );
        }

        // 2. StrictEncryptTypeHandler 字段加密主密钥强校验（防空、防占位符、防非法长度）
        validateProductionCryptoSecretKey(resolveCryptoSecretKey());

        // 3. 出站 Webhook 全链路 HTTPS 与私网 SSRF 强守卫
        WebhookProperties webhookProperties = webhookPropertiesProvider.getIfAvailable();
        if (webhookProperties == null || !webhookProperties.isEnabled() || webhookProperties.getSecurity() == null) {
            throw new IllegalStateException(
                    "生产环境启用 ext-open-platform 时必须装配并开启 WebhookProperties（ateng.boot.webhook.enabled=true）"
            );
        }
        WebhookProperties.SecurityProperties security = webhookProperties.getSecurity();
        if (!security.isRequireHttps()) {
            throw new IllegalStateException(
                    "生产环境启用 ext-open-platform 时 ateng.boot.webhook.security.require-https 必须为 true"
            );
        }
        if (!security.isBlockPrivateAddresses()) {
            throw new IllegalStateException(
                    "生产环境启用 ext-open-platform 时 ateng.boot.webhook.security.block-private-addresses 必须为 true"
            );
        }

        // 4. 严禁生产环境残留任何临时 HTTP / 内网测试白名单放行条目
        if (hasAnyNonBlankEntry(security.getHttpAllowedHosts())) {
            throw new IllegalStateException(
                    "生产环境严禁配置 ateng.boot.webhook.security.http-allowed-hosts 白名单"
            );
        }
        if (hasAnyNonBlankEntry(security.getPrivateAddressAllowedHosts())) {
            throw new IllegalStateException(
                    "生产环境严禁配置 ateng.boot.webhook.security.private-address-allowed-hosts 白名单"
            );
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
            throw new IllegalStateException(
                    "生产环境启用 ext-open-platform 时必须配置有效的 " + CRYPTO_SECRET_KEY_PROPERTY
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
            // 非 Base64 格式，继续抛出密钥长度异常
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

    private static boolean hasAnyNonBlankEntry(List<String> entries) {
        if (CollectionUtils.isEmpty(entries)) {
            return false;
        }
        for (String entry : entries) {
            if (StringUtils.hasText(entry)) {
                return true;
            }
        }
        return false;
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
