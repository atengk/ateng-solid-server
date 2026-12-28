package io.github.atengk.solid.ext.member.storage.guard;

import io.github.atengk.boot.mybatisplus.properties.MybatisPlusProperties;
import io.github.atengk.boot.social.config.AppleAppConfig;
import io.github.atengk.boot.social.properties.AtengSocialProperties;
import io.github.atengk.solid.ext.member.api.properties.SolidExtMemberProperties;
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
 * 强校 MyBatis-Plus 字段加密主密钥（非空、非占位符且 16/24/32 字节）、{@code StringRedisTemplate} 已装配，
 * 并熔断全部 {@code ateng-boot-social} 高危默认开关与非生产离线协议替身端点覆写。
 *
 * @author Ateng
 * @since 2026-12-24
 */
public class ExtMemberStorageProdFailFastGuard implements SmartInitializingSingleton {

    private static final String STRING_REDIS_TEMPLATE_CLASS =
            "org.springframework.data.redis.core.StringRedisTemplate";
    private static final String CRYPTO_SECRET_KEY_PROPERTY = "ateng.boot.mybatis-plus.crypto.secret-key";
    private static final String SOCIAL_CONTROLLER_ENABLED_KEY = "ateng.boot.social.controller.enabled";
    private static final String SOCIAL_SESSION_AUTO_ISSUE_KEY = "ateng.boot.social.session.auto-issue";
    private static final String SOCIAL_OIDC_ALLOW_INSECURE_HTTP_KEY = "ateng.boot.social.oidc.allow-insecure-http";

    private final SolidExtMemberProperties properties;
    private final Environment environment;
    private final ListableBeanFactory beanFactory;
    private final ObjectProvider<MybatisPlusProperties> mybatisPlusPropertiesProvider;
    private final ObjectProvider<AtengSocialProperties> atengSocialPropertiesProvider;

    /**
     * 仅校验加密密钥与 Redis 的向下兼容 4 参构造器。
     *
     * @param properties                    会员扩展配置
     * @param environment                   运行环境
     * @param beanFactory                   Bean 工厂
     * @param mybatisPlusPropertiesProvider 持久层加密配置提供器
     */
    public ExtMemberStorageProdFailFastGuard(
            SolidExtMemberProperties properties,
            Environment environment,
            ListableBeanFactory beanFactory,
            ObjectProvider<MybatisPlusProperties> mybatisPlusPropertiesProvider
    ) {
        this(properties, environment, beanFactory, mybatisPlusPropertiesProvider, null);
    }

    /**
     * 完整 5 参构造器（同时覆盖共享社交底座高危开关与非生产端点覆写强熔断）。
     *
     * @param properties                    会员扩展配置
     * @param environment                   运行环境
     * @param beanFactory                   Bean 工厂
     * @param mybatisPlusPropertiesProvider 持久层加密配置提供器
     * @param atengSocialPropertiesProvider 共享社交底座配置提供器（可空）
     */
    public ExtMemberStorageProdFailFastGuard(
            SolidExtMemberProperties properties,
            Environment environment,
            ListableBeanFactory beanFactory,
            ObjectProvider<MybatisPlusProperties> mybatisPlusPropertiesProvider,
            ObjectProvider<AtengSocialProperties> atengSocialPropertiesProvider
    ) {
        this.properties = properties;
        this.environment = environment;
        this.beanFactory = beanFactory;
        this.mybatisPlusPropertiesProvider = mybatisPlusPropertiesProvider;
        this.atengSocialPropertiesProvider = atengSocialPropertiesProvider;
    }

    @Override
    public void afterSingletonsInstantiated() {
        validate();
    }

    /**
     * 在生产 Profile 且扩展启用态执行加密主密钥、分布式 Redis、社交高危开关与非生产端点覆写强校验，失败立即阻断启动。
     */
    public void validate() {
        if (properties == null || !properties.isEnabled() || !isProdProfileActive(environment)) {
            return;
        }
        // 1. 主密钥与分布式缓存基线校验
        validateProductionCryptoSecretKey(resolveCryptoSecretKey());
        if (!hasBeanOfType(STRING_REDIS_TEMPLATE_CLASS)) {
            throw new IllegalStateException("生产环境启用 ext-member-storage 必须装配 StringRedisTemplate");
        }
        // 2. 共享社交底座高危默认开关熔断
        validateSocialFoundationGuards();
        // 3. 非生产联调/E2E 端点覆写熔断
        validateNonProdEndpointOverrides();
    }

    private void validateSocialFoundationGuards() {
        AtengSocialProperties socialProps = atengSocialPropertiesProvider != null
                ? atengSocialPropertiesProvider.getIfAvailable()
                : null;
        boolean controllerEnabled = (socialProps != null && socialProps.getController() != null
                && socialProps.getController().isEnabled())
                || isEnvTrue(SOCIAL_CONTROLLER_ENABLED_KEY);
        if (controllerEnabled) {
            throw new IllegalStateException(
                    "生产环境严禁开启底座内置默认社交控制器 " + SOCIAL_CONTROLLER_ENABLED_KEY + "=true"
            );
        }
        boolean autoIssue = (socialProps != null && socialProps.getSession() != null
                && socialProps.getSession().isAutoIssue())
                || isEnvTrue(SOCIAL_SESSION_AUTO_ISSUE_KEY);
        if (autoIssue) {
            throw new IllegalStateException(
                    "生产环境严禁开启底座自动签发会话开关 " + SOCIAL_SESSION_AUTO_ISSUE_KEY + "=true"
            );
        }
        boolean oidcInsecureHttp = (socialProps != null && socialProps.getOidc() != null
                && socialProps.getOidc().isAllowInsecureHttp())
                || isEnvTrue(SOCIAL_OIDC_ALLOW_INSECURE_HTTP_KEY);
        if (oidcInsecureHttp) {
            throw new IllegalStateException(
                    "生产环境严禁开启 OIDC 明文 HTTP 开关 " + SOCIAL_OIDC_ALLOW_INSECURE_HTTP_KEY + "=true"
            );
        }
    }

    private void validateNonProdEndpointOverrides() {
        if (StringUtils.hasText(properties.getWechatOpenBaseUrl())) {
            throw new IllegalStateException(
                    "生产环境严禁配置非生产联调项 ateng.solid.ext.member.wechat-open-base-url"
            );
        }
        SolidExtMemberProperties.Apple apple = properties.getApple();
        if (apple == null) {
            return;
        }
        if (apple.isAllowInsecureHttp()) {
            throw new IllegalStateException(
                    "生产环境严禁开启 ateng.solid.ext.member.apple.allow-insecure-http=true"
            );
        }
        assertOfficialOrBlankEndpoint("issuer-uri", apple.getIssuerUri(), AppleAppConfig.DEFAULT_ISSUER_URI);
        assertOfficialOrBlankEndpoint("jwks-uri", apple.getJwksUri(), AppleAppConfig.DEFAULT_JWKS_URI);
        assertOfficialOrBlankEndpoint("token-uri", apple.getTokenUri(), AppleAppConfig.DEFAULT_TOKEN_URI);
        assertOfficialOrBlankEndpoint("revocation-uri", apple.getRevocationUri(), AppleAppConfig.DEFAULT_REVOCATION_URI);
    }

    private static void assertOfficialOrBlankEndpoint(String fieldName, String configuredValue, String officialDefault) {
        if (!StringUtils.hasText(configuredValue)) {
            return;
        }
        if (!officialDefault.equalsIgnoreCase(configuredValue.trim())) {
            throw new IllegalStateException(
                    "生产环境严禁覆写 Apple 端点 ateng.solid.ext.member.apple." + fieldName
            );
        }
    }

    private boolean isEnvTrue(String key) {
        return environment != null && Boolean.TRUE.equals(environment.getProperty(key, Boolean.class));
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

    /**
     * 判断当前活跃 Spring Profile 是否属于生产环境。
     *
     * @param env Spring 运行环境
     * @return 命中 {@code prod}/{@code production}/{@code prod-*}/{@code prod_*} 时返回 {@code true}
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
