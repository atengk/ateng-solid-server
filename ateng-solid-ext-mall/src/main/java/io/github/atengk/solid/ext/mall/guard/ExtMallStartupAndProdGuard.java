package io.github.atengk.solid.ext.mall.guard;

import io.github.atengk.boot.mybatisplus.properties.MybatisPlusProperties;
import io.github.atengk.solid.common.spi.extension.SolidExtensionDescriptor;
import io.github.atengk.solid.ext.mall.properties.SolidExtMallProperties;
import io.github.atengk.solid.ext.member.api.service.RemoteMemberService;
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
 * 精简示范精品商城（{@code ext-mall}）启动期 Fail-Fast 安全守卫：
 * 全环境强校验前置 {@code ext-member} 与 {@link RemoteMemberService} 已就绪，
 * 生产环境额外强制校验字段加密主密钥、模拟支付双锁死、禁用秒级超时覆写与 {@code StringRedisTemplate} 已装配。
 *
 * @author Ateng
 * @since 2026-12-25
 */
@RequiredArgsConstructor
public class ExtMallStartupAndProdGuard implements SmartInitializingSingleton {

    private static final String EXTENSION_MEMBER = "member";
    private static final String MEMBER_ENABLED_PROPERTY = "ateng.solid.ext.member.enabled";
    private static final String CRYPTO_SECRET_KEY_PROPERTY = "ateng.boot.mybatis-plus.crypto.secret-key";
    private static final String STRING_REDIS_TEMPLATE_CLASS =
            "org.springframework.data.redis.core.StringRedisTemplate";

    private final SolidExtMallProperties properties;
    private final Environment environment;
    private final ListableBeanFactory beanFactory;
    private final ObjectProvider<RemoteMemberService> remoteMemberServiceProvider;
    private final ObjectProvider<SolidExtensionDescriptor> extensionDescriptorsProvider;
    private final ObjectProvider<MybatisPlusProperties> mybatisPlusPropertiesProvider;

    @Override
    public void afterSingletonsInstantiated() {
        validate();
    }

    /**
     * 在扩展启用态执行全环境前置依赖强校验与生产环境四项硬熔断校验，失败立即阻断启动。
     */
    public void validate() {
        if (properties == null || !properties.isEnabled()) {
            return;
        }
        validateMemberPrerequisite();
        if (!isProdProfileActive(environment)) {
            return;
        }
        validateProductionCryptoSecretKey(resolveCryptoSecretKey());
        if (properties.isMockPayEnabled() || properties.isAllowMockInProd()) {
            throw new IllegalStateException(
                    "生产环境启用 ext-mall 严禁开启 mock-pay-enabled 或 allow-mock-in-prod"
            );
        }
        if (properties.getOrderExpireSecondsOverride() > 0) {
            throw new IllegalStateException(
                    "生产环境启用 ext-mall 严禁配置 order-expire-seconds-override"
            );
        }
        if (!hasBeanOfType(STRING_REDIS_TEMPLATE_CLASS)) {
            throw new IllegalStateException("生产环境启用 ext-mall 必须装配 StringRedisTemplate");
        }
    }

    private void validateMemberPrerequisite() {
        boolean memberEnabled = environment != null
                && Boolean.TRUE.equals(environment.getProperty(MEMBER_ENABLED_PROPERTY, Boolean.class));
        if (!memberEnabled) {
            throw new IllegalStateException(
                    "启用 ext-mall 必须同时启用前置扩展 ext-member（" + MEMBER_ENABLED_PROPERTY + "=true）"
            );
        }
        RemoteMemberService memberService = remoteMemberServiceProvider != null
                ? remoteMemberServiceProvider.getIfAvailable()
                : null;
        if (memberService == null) {
            throw new IllegalStateException("启用 ext-mall 必须装配前置 RemoteMemberService Bean");
        }
        boolean memberDescriptorPresent = extensionDescriptorsProvider != null
                && extensionDescriptorsProvider.stream()
                .anyMatch(descriptor -> descriptor != null && EXTENSION_MEMBER.equals(descriptor.getExtensionId()));
        if (!memberDescriptorPresent) {
            throw new IllegalStateException("启用 ext-mall 必须注册前置 ext-member 扩展描述符");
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
