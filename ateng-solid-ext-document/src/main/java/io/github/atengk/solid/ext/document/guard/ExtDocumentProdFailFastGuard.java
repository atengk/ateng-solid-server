package io.github.atengk.solid.ext.document.guard;

import io.github.atengk.boot.document.font.DocumentFontResolver;
import io.github.atengk.boot.document.font.ResolvedFont;
import io.github.atengk.boot.document.properties.DocumentPdfProperties;
import io.github.atengk.solid.ext.document.properties.SolidExtDocumentProperties;
import lombok.RequiredArgsConstructor;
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
 * 生产环境启用 {@code ext-document} 启动期三项 Fail-Fast 硬守卫。
 * <p>
 * 当 {@code ateng.solid.ext.document.enabled=true} 且处于生产 Profile（{@code prod}/{@code production}）时，强校验：
 * 宿主机存在可用 CJK 中文字体、启用 Gotenberg 时地址为合法无明文凭据 {@code http}/{@code https} URI，以及
 * 分布式协调 {@code StringRedisTemplate} Bean 已就绪。
 * </p>
 *
 * @author Ateng
 * @since 2026-12-17
 */
@RequiredArgsConstructor
public class ExtDocumentProdFailFastGuard implements SmartInitializingSingleton {

    private static final String STRING_REDIS_TEMPLATE_CLASS =
            "org.springframework.data.redis.core.StringRedisTemplate";

    private final SolidExtDocumentProperties properties;
    private final Environment environment;
    private final ListableBeanFactory beanFactory;
    private final ObjectProvider<DocumentFontResolver> fontResolverProvider;

    @Override
    public void afterSingletonsInstantiated() {
        validate();
    }

    /**
     * 执行生产环境文档中心三项运行底线硬阻断检查（关闭态或非生产 Profile 直接放行）。
     */
    public void validate() {
        if (properties == null || !properties.isEnabled() || !isProductionProfile(environment)) {
            return;
        }

        // 1. 宿主机可用 CJK 字体探活（防止运行时加印防泄密水印或 AcroForm 展平缺字失败）
        validateCjkFontAvailable();

        // 2. 启用外置 Gotenberg 时强校验为合法无明文凭据 http/https URI
        if (properties.getGotenberg() != null && properties.getGotenberg().isEnabled()) {
            validateGotenbergBaseUrl(properties.getGotenberg().getBaseUrl());
        }

        // 3. 分布式协调 Redis 就绪（确保大 PDF 上传会话令牌与 03:55 清理互斥锁不退化为单机内存态）
        if (!hasStringRedisTemplateBean()) {
            throw new IllegalStateException(
                    "生产环境启用 ext-document 时必须装配 StringRedisTemplate，严禁退化为单机内存态上传会话与清理锁"
            );
        }
    }

    private void validateCjkFontAvailable() {
        DocumentFontResolver resolver = fontResolverProvider != null
                ? fontResolverProvider.getIfAvailable()
                : null;
        if (resolver == null) {
            DocumentPdfProperties pdfProperties = new DocumentPdfProperties();
            if (StringUtils.hasText(properties.getWatermarkFontPath())) {
                pdfProperties.setFontPath(properties.getWatermarkFontPath().trim());
            }
            resolver = new DocumentFontResolver(pdfProperties);
        }
        ResolvedFont resolved;
        try {
            resolved = resolver.resolveFont();
        } catch (Exception ex) {
            throw new IllegalStateException(
                    "生产环境启用 ext-document 时未探测到可用 CJK 中文字体，请安装中文字体或配置 watermark-font-path",
                    ex
            );
        }
        if (resolved == null) {
            throw new IllegalStateException(
                    "生产环境启用 ext-document 时未探测到可用 CJK 中文字体，请安装中文字体或配置 watermark-font-path"
            );
        }
    }

    private static void validateGotenbergBaseUrl(String rawUrl) {
        if (!StringUtils.hasText(rawUrl)) {
            throw new IllegalStateException(
                    "生产环境启用 Gotenberg 转换时必须配置 ateng.solid.ext.document.gotenberg.base-url"
            );
        }
        String trimmed = rawUrl.trim();
        if (isPlaceholder(trimmed)) {
            throw new IllegalStateException(
                    "生产环境禁止使用占位符作为 ateng.solid.ext.document.gotenberg.base-url"
            );
        }
        URI uri;
        try {
            uri = URI.create(trimmed);
        } catch (IllegalArgumentException ex) {
            throw new IllegalStateException(
                    "ateng.solid.ext.document.gotenberg.base-url 不是合法 URI: " + trimmed,
                    ex
            );
        }
        String scheme = uri.getScheme();
        if ((!"http".equalsIgnoreCase(scheme) && !"https".equalsIgnoreCase(scheme))
                || !StringUtils.hasText(uri.getHost())) {
            throw new IllegalStateException(
                    "生产环境 ateng.solid.ext.document.gotenberg.base-url 必须使用合法 http 或 https 地址"
            );
        }
        if (StringUtils.hasText(uri.getRawUserInfo())
                || (uri.getRawAuthority() != null && uri.getRawAuthority().contains("@"))) {
            throw new IllegalStateException(
                    "生产环境 ateng.solid.ext.document.gotenberg.base-url 严禁包含明文用户名或口令凭据"
            );
        }
        if (uri.getRawQuery() != null || uri.getRawFragment() != null) {
            throw new IllegalStateException(
                    "ateng.solid.ext.document.gotenberg.base-url 严禁包含查询参数(?)或锚点(#)"
            );
        }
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

    private static boolean isProductionProfile(Environment environment) {
        if (environment == null) {
            return false;
        }
        for (String profile : environment.getActiveProfiles()) {
            if (profile == null) {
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

    private static boolean isPlaceholder(String value) {
        String upper = value.toUpperCase(Locale.ROOT);
        return value.contains("${")
                || upper.startsWith("YOUR_")
                || upper.contains("CHANGE_ME")
                || upper.contains("PLACEHOLDER");
    }
}
