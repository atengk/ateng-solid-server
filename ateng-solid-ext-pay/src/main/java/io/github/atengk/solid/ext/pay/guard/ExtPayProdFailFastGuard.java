package io.github.atengk.solid.ext.pay.guard;

import io.github.atengk.boot.mybatisplus.properties.MybatisPlusProperties;
import io.github.atengk.solid.ext.pay.properties.SolidExtPayProperties;
import io.github.atengk.solid.ext.pay.support.PayLogicalKeySupport;
import lombok.RequiredArgsConstructor;
import org.springframework.beans.factory.BeanFactoryUtils;
import org.springframework.beans.factory.ListableBeanFactory;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.SmartInitializingSingleton;
import org.springframework.core.env.Environment;
import org.springframework.util.ClassUtils;
import org.springframework.util.StringUtils;

import java.net.InetAddress;
import java.net.URI;
import java.net.UnknownHostException;
import java.nio.charset.StandardCharsets;
import java.util.Base64;
import java.util.Locale;

/**
 * 生产环境启用 {@code ext-pay} 启动期四项 Fail-Fast 硬守卫。
 * <p>
 * 当 {@code ateng.solid.ext.pay.enabled=true} 且处于生产 Profile 时，强校验：
 * 主加密密钥合法性、分布式 Redis Bean 就绪、禁用 {@code MOCK} 通道及合法非回环 {@code https://} 回调基址。
 * </p>
 *
 * @author Ateng
 * @since 2026-12-17
 */
@RequiredArgsConstructor
public class ExtPayProdFailFastGuard implements SmartInitializingSingleton {

    private static final String STRING_REDIS_TEMPLATE_CLASS =
            "org.springframework.data.redis.core.StringRedisTemplate";
    private static final String CRYPTO_SECRET_KEY_PROPERTY =
            "ateng.boot.mybatis-plus.crypto.secret-key";

    private final SolidExtPayProperties properties;
    private final Environment environment;
    private final ListableBeanFactory beanFactory;
    private final ObjectProvider<MybatisPlusProperties> mybatisPlusPropertiesProvider;

    @Override
    public void afterSingletonsInstantiated() {
        validate();
    }

    /**
     * 执行生产环境支付中心四项安全底线硬阻断检查（关闭态或非生产 Profile 直接放行）。
     */
    public void validate() {
        if (!properties.isEnabled() || !PayLogicalKeySupport.isProductionProfile(environment)) {
            return;
        }

        // 1. 强加密主密钥非空、非占位符且满足 16/24/32 字节
        validateCryptoSecretKey(resolveCryptoSecretKey());

        // 2. 分布式协调 Redis 就绪（确保防超退锁、扫单/对账锁与商户热驱逐不退化为单机内存态）
        if (!hasStringRedisTemplateBean()) {
            throw new IllegalStateException(
                    "生产环境启用 ext-pay 时必须装配 StringRedisTemplate，严禁退化为单机内存锁或无集群驱逐"
            );
        }

        // 3. 生产环境严禁启用 MOCK 模拟支付通道
        if (properties.isAllowMockInProd()) {
            throw new IllegalStateException(
                    "生产环境严禁开启 ateng.solid.ext.pay.allow-mock-in-prod=true"
            );
        }

        // 4. 校验对外回调基址必须为合法非回环 https:// 基址且不含查询串/锚点
        validatePublicNotifyBaseUrl(properties.getPublicNotifyBaseUrl());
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

    private static void validateCryptoSecretKey(String rawKey) {
        if (!StringUtils.hasText(rawKey)) {
            throw new IllegalStateException(
                    "生产环境启用 ext-pay 时必须配置有效的 " + CRYPTO_SECRET_KEY_PROPERTY
            );
        }
        String trimmed = rawKey.trim();
        if (isPlaceholder(trimmed)) {
            throw new IllegalStateException(
                    "生产环境禁止使用占位符作为 " + CRYPTO_SECRET_KEY_PROPERTY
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
            // 非 Base64 编码，继续抛出非法长度异常
        }
        throw new IllegalStateException(
                "生产环境 " + CRYPTO_SECRET_KEY_PROPERTY + " 必须为 16 / 24 / 32 字节（原文或 Base64 编码）"
        );
    }

    private static void validatePublicNotifyBaseUrl(String rawUrl) {
        if (!StringUtils.hasText(rawUrl)) {
            throw new IllegalStateException(
                    "生产环境启用 ext-pay 时必须配置 ateng.solid.ext.pay.public-notify-base-url"
            );
        }
        String trimmed = rawUrl.trim();
        if (isPlaceholder(trimmed)) {
            throw new IllegalStateException(
                    "生产环境禁止使用占位符作为 ateng.solid.ext.pay.public-notify-base-url"
            );
        }
        URI uri;
        try {
            uri = URI.create(trimmed);
        } catch (IllegalArgumentException ex) {
            throw new IllegalStateException(
                    "ateng.solid.ext.pay.public-notify-base-url 不是合法 URI: " + trimmed,
                    ex
            );
        }
        if (!"https".equalsIgnoreCase(uri.getScheme()) || !StringUtils.hasText(uri.getHost())) {
            throw new IllegalStateException(
                    "生产环境 ateng.solid.ext.pay.public-notify-base-url 必须使用合法 https:// 域名或公网地址"
            );
        }
        if (uri.getRawQuery() != null || uri.getRawFragment() != null) {
            throw new IllegalStateException(
                    "ateng.solid.ext.pay.public-notify-base-url 严禁包含查询参数(?)或锚点(#)"
            );
        }
        String host = uri.getHost().toLowerCase(Locale.ROOT);
        if (isLoopbackHost(host)) {
            throw new IllegalStateException(
                    "生产环境 ateng.solid.ext.pay.public-notify-base-url 严禁指向 localhost 或回环地址: " + host
            );
        }
    }

    private static boolean isLoopbackHost(String host) {
        if ("localhost".equals(host) || host.endsWith(".localhost")
                || "127.0.0.1".equals(host) || "0.0.0.0".equals(host)
                || "::1".equals(host) || "[::1]".equals(host)) {
            return true;
        }
        try {
            String normalizedIpHost = host.startsWith("[") && host.endsWith("]")
                    ? host.substring(1, host.length() - 1)
                    : host;
            // 仅对字面 IP 执行解析判断，避免启动期对外部公网域名触发无超时 DNS 阻塞
            if (isIpLiteral(normalizedIpHost)) {
                return InetAddress.getByName(normalizedIpHost).isLoopbackAddress();
            }
        } catch (UnknownHostException ignored) {
            return false;
        }
        return false;
    }

    private static boolean isIpLiteral(String host) {
        if (host.contains(":")) {
            return true;
        }
        return host.matches("^\\d{1,3}(\\.\\d{1,3}){3}$");
    }

    private static boolean isPlaceholder(String value) {
        String upper = value.toUpperCase(Locale.ROOT);
        return value.contains("${")
                || upper.startsWith("YOUR_")
                || upper.contains("CHANGE_ME")
                || upper.contains("PLACEHOLDER");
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
