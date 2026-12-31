package io.github.atengk.solid.ext.portal.guard;

import io.github.atengk.boot.storage.properties.StorageProperties;
import io.github.atengk.boot.web.captcha.template.CaptchaTemplate;
import io.github.atengk.solid.common.properties.SolidTenantProperties;
import io.github.atengk.solid.ext.portal.properties.SolidExtPortalProperties;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.BeanFactoryUtils;
import org.springframework.beans.factory.ListableBeanFactory;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.SmartInitializingSingleton;
import org.springframework.core.env.Environment;
import org.springframework.util.ClassUtils;
import org.springframework.util.StringUtils;

import java.net.URI;
import java.util.Locale;

/**
 * 企业门户扩展（{@code ext-portal}）生产环境启动期 Fail-Fast 安全守卫。
 * <p>
 * 仅在扩展启用且激活生产 Profile 时校验四项硬安全基线：
 * ① 多租户开启时强制 {@code StringRedisTemplate} 可用（保障纯 L2 租户实时截断、草稿预览令牌共享及分布式防刷一致）；
 * ② 配置了 {@code public-base-url} 时必须为合法 {@code https://} 绝对基址（不以 {@code /} 结尾）且严禁与 {@code storage.type=local} 并存；
 * ③ 开启留资且开启图形验证码时强制 {@link CaptchaTemplate} 已装配；
 * ④ 严禁在生产环境开启 {@code allow-local-test-domains}。
 * </p>
 *
 * @author Ateng
 * @since 2026-12-31
 */
@Slf4j
@RequiredArgsConstructor
public class ExtPortalProdFailFastGuard implements SmartInitializingSingleton {

    private static final String STRING_REDIS_TEMPLATE_CLASS =
            "org.springframework.data.redis.core.StringRedisTemplate";
    private static final String LOCAL_STORAGE_TYPE = "local";

    private final SolidExtPortalProperties properties;
    private final Environment environment;
    private final ListableBeanFactory beanFactory;
    private final ObjectProvider<SolidTenantProperties> tenantPropertiesProvider;
    private final ObjectProvider<StorageProperties> storagePropertiesProvider;
    private final ObjectProvider<CaptchaTemplate> captchaTemplateProvider;

    @Override
    public void afterSingletonsInstantiated() {
        validate();
    }

    /**
     * 执行生产环境启动安全基线校验，任意一项不满足时立即抛出 {@link IllegalStateException} 阻断启动。
     */
    public void validate() {
        if (properties == null || !properties.isEnabled()) {
            return;
        }
        if (!isProdProfileActive(environment)) {
            return;
        }
        // 1. 禁止生产环境开启保留测试域名白名单
        if (properties.isAllowLocalTestDomains()) {
            throw new IllegalStateException(
                    "生产环境启用 ext-portal 严禁开启 allow-local-test-domains"
            );
        }
        // 2. 多租户开启时强制要求 Redis 就绪
        SolidTenantProperties tenantProperties = tenantPropertiesProvider != null
                ? tenantPropertiesProvider.getIfAvailable()
                : null;
        if (tenantProperties != null && tenantProperties.isEnabled()
                && !hasBeanOfType(STRING_REDIS_TEMPLATE_CLASS)) {
            throw new IllegalStateException(
                    "生产环境开启多租户并启用 ext-portal 必须装配 StringRedisTemplate"
            );
        }
        // 3. 校验公开媒体基址与存储驱动一致性
        validatePublicBaseUrlAndStorage();
        // 4. 开启留资验证码时强校 CaptchaTemplate 已装配
        SolidExtPortalProperties.LeadProperties lead = properties.getLead();
        if (lead != null && lead.isEnabled() && lead.isCaptchaEnabled()) {
            CaptchaTemplate captchaTemplate = captchaTemplateProvider != null
                    ? captchaTemplateProvider.getIfAvailable()
                    : null;
            if (captchaTemplate == null) {
                throw new IllegalStateException(
                        "生产环境启用 ext-portal 留资验证码时必须装配 CaptchaTemplate"
                );
            }
        }
    }

    private void validatePublicBaseUrlAndStorage() {
        StorageProperties storageProperties = storagePropertiesProvider != null
                ? storagePropertiesProvider.getIfAvailable()
                : null;
        String driverType = storageProperties != null ? storageProperties.getType() : null;
        boolean isLocalStorage = LOCAL_STORAGE_TYPE.equalsIgnoreCase(driverType);
        String publicBaseUrl = properties.getPublicBaseUrl();

        if (!StringUtils.hasText(publicBaseUrl)) {
            if (isLocalStorage) {
                log.warn("生产环境 ext-portal 当前使用 local 存储且未配置 public-base-url，将降级签发预签名下载链接，集群部署请切换共享对象存储");
            }
            return;
        }
        String trimmed = publicBaseUrl.trim();
        if (trimmed.endsWith("/")) {
            throw new IllegalStateException(
                    "生产环境 ateng.solid.ext.portal.public-base-url 不得以 '/' 结尾"
            );
        }
        URI uri;
        try {
            uri = URI.create(trimmed);
        } catch (IllegalArgumentException ex) {
            throw new IllegalStateException(
                    "生产环境 ateng.solid.ext.portal.public-base-url 格式不合法: " + trimmed, ex
            );
        }
        if (!"https".equalsIgnoreCase(uri.getScheme())
                || !StringUtils.hasText(uri.getHost())
                || uri.getRawQuery() != null
                || uri.getRawFragment() != null) {
            throw new IllegalStateException(
                    "生产环境 ateng.solid.ext.portal.public-base-url 必须为合法无查询串的 https:// 基址"
            );
        }
        if (isLocalStorage) {
            throw new IllegalStateException(
                    "生产环境 ateng.solid.ext.portal.public-base-url 严禁与 ateng.boot.storage.type=local 并存"
            );
        }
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
     * 判断当前环境是否激活生产 Profile（兼容 {@code prod} / {@code production} / {@code prod-*} / {@code prod_*}）。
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
