package io.github.atengk.solid.ext.taskcenter.guard;

import io.github.atengk.boot.mybatisplus.properties.MybatisPlusProperties;
import io.github.atengk.solid.ext.taskcenter.properties.SolidExtTaskCenterProperties;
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
 * 生产环境启用 {@code ext-task-center} 扩展启动期 Fail-Fast 防呆守卫。
 * <p>
 * 当 {@code ateng.solid.ext.task-center.enabled=true} 且处于 {@code prod}/{@code production}/{@code prod-*}/{@code prod_*}
 * Profile 时，强硬校验分布式 {@code StringRedisTemplate} Bean 存在性与持久层加密主密钥合法性，任一失守即抛出
 * {@link IllegalStateException} 中止应用启动。
 * </p>
 *
 * @author Ateng
 * @since 2026-12-15
 */
@RequiredArgsConstructor
public class ExtTaskCenterProdFailFastGuard implements SmartInitializingSingleton {

    private static final String STRING_REDIS_TEMPLATE_CLASS =
            "org.springframework.data.redis.core.StringRedisTemplate";
    private static final String CRYPTO_SECRET_KEY_PROPERTY =
            "ateng.boot.mybatis-plus.crypto.secret-key";

    private final SolidExtTaskCenterProperties taskCenterProperties;
    private final Environment environment;
    private final ListableBeanFactory beanFactory;
    private final ObjectProvider<MybatisPlusProperties> mybatisPlusPropertiesProvider;

    @Override
    public void afterSingletonsInstantiated() {
        validate();
    }

    /**
     * 执行生产环境异步任务中心安全基线巡检（非生产 Profile 或扩展关闭态直接放行）。
     */
    public void validate() {
        if (!taskCenterProperties.isEnabled() || !isProductionProfile(environment)) {
            return;
        }

        // 1. 强制验证分布式 Redis 基础设施就绪，防止多实例下退化为单机锁、本地取消与内存会话
        if (!hasStringRedisTemplateBean()) {
            throw new IllegalStateException(
                    "生产环境启用 ext-task-center 时必须装配 StringRedisTemplate，严禁单机内存上传会话、本地并发锁与假取消"
            );
        }

        // 2. 强制验证 StrictEncryptTypeHandler 主密钥非空、非占位符且长度合法（16/24/32 字节）
        validateProductionCryptoSecretKey(resolveCryptoSecretKey());
    }

    /**
     * 判断当前运行环境是否处于生产 Profile。
     *
     * @param environment Spring 环境对象
     * @return 生产环境返回 {@code true}
     */
    public static boolean isProductionProfile(Environment environment) {
        if (environment == null) {
            return false;
        }
        for (String profile : environment.getActiveProfiles()) {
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
                    "生产环境启用 ext-task-center 时必须配置有效的 " + CRYPTO_SECRET_KEY_PROPERTY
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
}
