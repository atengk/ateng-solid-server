package io.github.atengk.solid.ext.auth.mfa.storage.guard;

import io.github.atengk.boot.mfa.enums.MfaReplayFailurePolicy;
import io.github.atengk.boot.mfa.properties.MfaProperties;
import io.github.atengk.boot.mfa.replay.MfaReplayGuard;
import io.github.atengk.boot.mfa.replay.RedisMfaReplayGuard;
import io.github.atengk.boot.mfa.template.MfaTemplate;
import io.github.atengk.boot.mybatisplus.properties.MybatisPlusProperties;
import io.github.atengk.solid.ext.auth.mfa.api.properties.SolidExtAuthMfaProperties;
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
 * 生产环境启用 {@code ext-auth-mfa} 时持久化切片（{@code ext-auth-mfa-storage}）启动期 Fail-Fast 防呆守卫。
 * <p>
 * 在 {@code prod}/{@code production}/{@code prod-*}/{@code prod_*} 环境下强制拦截以下不安全装配：
 * 缺少 {@code StringRedisTemplate}、缺少 {@code MfaTemplate}、防重放守卫退化为单机内存实现、
 * 防重放降级策略放开为 {@code FAIL_OPEN}、加密密钥缺失/占位符/字节长度非法或签发方非法。
 * </p>
 *
 * @author Ateng
 * @since 2026-12-11
 */
@RequiredArgsConstructor
public class ExtAuthMfaStorageProdFailFastGuard implements SmartInitializingSingleton {

    private static final String STRING_REDIS_TEMPLATE_CLASS =
            "org.springframework.data.redis.core.StringRedisTemplate";
    private static final String CRYPTO_SECRET_KEY_PROPERTY =
            "ateng.boot.mybatis-plus.crypto.secret-key";

    private final SolidExtAuthMfaProperties mfaProperties;
    private final Environment environment;
    private final ListableBeanFactory beanFactory;
    private final ObjectProvider<MfaTemplate> mfaTemplateProvider;
    private final ObjectProvider<MfaReplayGuard> mfaReplayGuardProvider;
    private final ObjectProvider<MfaProperties> bootMfaPropertiesProvider;
    private final ObjectProvider<MybatisPlusProperties> mybatisPlusPropertiesProvider;

    @Override
    public void afterSingletonsInstantiated() {
        validate();
    }

    /**
     * 执行生产环境持久化切片启动期硬阻断巡检（非生产或扩展关闭态自动放行）。
     */
    public void validate() {
        if (!mfaProperties.isEnabled() || !isProdProfileActive(environment)) {
            return;
        }

        // 1. 分布式 Redis 客户端、MFA 门面与分布式防重放守卫校验
        if (!hasStringRedisTemplateBean()) {
            throw new IllegalStateException(
                    "生产环境启用 ext-auth-mfa 时必须装配 StringRedisTemplate，严禁退化为单机内存存储"
            );
        }
        if (mfaTemplateProvider.getIfAvailable() == null) {
            throw new IllegalStateException(
                    "生产环境启用 ext-auth-mfa 时容器必须装配 MfaTemplate（请勿覆盖关闭 ateng.boot.mfa.enabled）"
            );
        }
        MfaReplayGuard replayGuard = mfaReplayGuardProvider.getIfAvailable();
        if (!(replayGuard instanceof RedisMfaReplayGuard)) {
            throw new IllegalStateException(
                    "生产环境启用 ext-auth-mfa 时防重放守卫必须为分布式 RedisMfaReplayGuard，严禁使用单机内存实现"
            );
        }

        // 2. 防重放存储故障策略 Fail-Closed 校验
        MfaProperties bootMfaProps = bootMfaPropertiesProvider.getIfAvailable();
        if (bootMfaProps == null
                || bootMfaProps.getReplay() == null
                || bootMfaProps.getReplay().getFailurePolicy() != MfaReplayFailurePolicy.FAIL_CLOSED) {
            throw new IllegalStateException(
                    "生产环境启用 ext-auth-mfa 时 ateng.boot.mfa.replay.failure-policy 必须为 FAIL_CLOSED"
            );
        }

        // 3. StrictEncryptTypeHandler 字段加密主密钥强校验（防空、防占位符、防非法长度）
        String secretKey = resolveCryptoSecretKey();
        validateProductionCryptoSecretKey(secretKey);

        // 4. 签发方标签格式校验
        mfaProperties.requireValidIssuer();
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
                    "生产环境启用 ext-auth-mfa 时必须配置有效的 " + CRYPTO_SECRET_KEY_PROPERTY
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
        ClassLoader classLoader = beanFactory != null ? beanFactory.getClass().getClassLoader() : getClass().getClassLoader();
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
