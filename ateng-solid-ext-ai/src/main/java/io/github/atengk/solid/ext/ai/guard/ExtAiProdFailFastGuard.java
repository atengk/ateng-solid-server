package io.github.atengk.solid.ext.ai.guard;

import io.github.atengk.boot.core.util.NetUtil;
import io.github.atengk.boot.milvus.properties.AtengMilvusProperties;
import io.github.atengk.boot.mybatisplus.properties.MybatisPlusProperties;
import io.github.atengk.solid.ext.ai.enums.AiVectorStoreMode;
import io.github.atengk.solid.ext.ai.properties.SolidExtAiProperties;
import io.github.atengk.solid.ext.ai.support.AiContextSupport;
import io.github.atengk.solid.ext.ai.support.AiEndpointSsrfGuard;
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
import java.util.List;
import java.util.Locale;
import java.util.Set;

/**
 * 生产环境启用 {@code ext-ai} 启动期四项 Fail-Fast 硬守卫。
 * <p>
 * 当 {@code ateng.solid.ext.ai.enabled=true} 且处于生产 Profile（{@code prod}/{@code production}）时，强校验：
 * 字段加密主密钥合法非弱默认、分布式 {@code StringRedisTemplate} 就绪、{@code milvus} 模式显式服务地址就绪，
 * 以及内网白名单严禁通配符与云元数据黑名单地址。
 * </p>
 *
 * @author Ateng
 * @since 2026-12-17
 */
@RequiredArgsConstructor
public class ExtAiProdFailFastGuard implements SmartInitializingSingleton {

    private static final String STRING_REDIS_TEMPLATE_CLASS =
            "org.springframework.data.redis.core.StringRedisTemplate";
    private static final List<String> CRYPTO_KEY_PROPERTIES = List.of(
            "ateng.boot.mybatis-plus.crypto.secret-key",
            "ateng.boot.mybatis-plus.encrypt.password",
            "ateng.boot.mybatis-plus.encrypt.secret-key"
    );
    private static final Set<String> WEAK_DEFAULT_KEYS = Set.of(
            "change-me",
            "changeme",
            "123456",
            "1234567890123456",
            "0000000000000000",
            "ateng-solid-dev-key",
            "default",
            "secret",
            "password",
            "dev-secret",
            "test-secret-key!"
    );

    private final SolidExtAiProperties properties;
    private final Environment environment;
    private final ListableBeanFactory beanFactory;
    private final ObjectProvider<MybatisPlusProperties> mybatisPlusPropertiesProvider;
    private final ObjectProvider<AtengMilvusProperties> milvusPropertiesProvider;

    @Override
    public void afterSingletonsInstantiated() {
        validate();
    }

    /**
     * 执行生产环境 AI 扩展四项安全与高可用底线校验（扩展关闭或非生产 Profile 直接放行）。
     */
    public void validate() {
        if (properties == null || !properties.isEnabled() || !AiContextSupport.isProductionProfile(environment)) {
            return;
        }

        // 1. 校验 @FieldEncrypt 字段加密主密钥合法且非弱默认
        validateCryptoMasterKey(resolveCryptoMasterKey());

        // 2. 校验分布式协调 StringRedisTemplate Bean 就绪（防配额、热驱逐与跨节点流取消退化）
        if (!hasStringRedisTemplateBean()) {
            throw new IllegalStateException(
                    "生产环境启用 ext-ai 时必须装配 StringRedisTemplate，严禁退化为单机内存态配额、缓存或流式取消"
            );
        }

        // 3. 当启用 milvus 模式时强校验显式服务端点，严禁退化连未配置回环地址
        if (properties.getVectorStore() != null
                && properties.getVectorStore().getMode() == AiVectorStoreMode.MILVUS) {
            validateMilvusEndpoint();
        }

        // 4. 校验 SSRF 内网白名单严禁通配符与云元数据硬黑名单
        validateAllowedInternalHosts(properties.getAllowedInternalHosts());
    }

    private String resolveCryptoMasterKey() {
        MybatisPlusProperties mpProps = mybatisPlusPropertiesProvider != null
                ? mybatisPlusPropertiesProvider.getIfAvailable()
                : null;
        if (mpProps != null && mpProps.getCrypto() != null && StringUtils.hasText(mpProps.getCrypto().getSecretKey())) {
            return mpProps.getCrypto().getSecretKey();
        }
        if (environment == null) {
            return null;
        }
        for (String key : CRYPTO_KEY_PROPERTIES) {
            try {
                String value = environment.getProperty(key);
                if (StringUtils.hasText(value)) {
                    return value;
                }
            } catch (IllegalArgumentException ex) {
                throw new IllegalStateException(
                        "生产环境禁止使用未解析占位符作为 AI 模型密钥主加密密钥 " + key,
                        ex
                );
            }
        }
        return null;
    }

    private static void validateCryptoMasterKey(String rawKey) {
        if (!StringUtils.hasText(rawKey)) {
            throw new IllegalStateException(
                    "生产环境启用 ext-ai 时必须配置有效的 ateng.boot.mybatis-plus.crypto.secret-key"
            );
        }
        String trimmed = rawKey.trim();
        if (isPlaceholder(trimmed)) {
            throw new IllegalStateException(
                    "生产环境禁止使用占位符作为 ateng.boot.mybatis-plus.crypto.secret-key"
            );
        }
        String lower = trimmed.toLowerCase(Locale.ROOT);
        if (WEAK_DEFAULT_KEYS.contains(lower) || lower.contains("change-me") || lower.contains("changeme")) {
            throw new IllegalStateException(
                    "生产环境禁止使用常见弱默认密钥作为 ateng.boot.mybatis-plus.crypto.secret-key"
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
            // 非 Base64 编码，继续校验失败分支
        }
        throw new IllegalStateException(
                "生产环境 ateng.boot.mybatis-plus.crypto.secret-key 必须为 16 / 24 / 32 字节（原文或 Base64 编码）"
        );
    }

    private void validateMilvusEndpoint() {
        AtengMilvusProperties milvusProps = milvusPropertiesProvider != null
                ? milvusPropertiesProvider.getIfAvailable()
                : null;
        String uri = milvusProps != null ? AiContextSupport.trimToNull(milvusProps.getUri()) : null;
        String host = milvusProps != null ? AiContextSupport.trimToNull(milvusProps.getHost()) : null;
        if (uri == null && environment != null) {
            uri = readEnvPropertySafe("ateng.boot.milvus.uri", "ateng.boot.milvus.uri");
        }
        if (host == null && environment != null) {
            host = readEnvPropertySafe("ateng.boot.milvus.host", "ateng.boot.milvus.host");
        }
        if (uri == null && host == null) {
            throw new IllegalStateException(
                    "生产环境启用 ext-ai milvus 向量模式时必须显式配置 ateng.boot.milvus.uri 或 host"
            );
        }
        String candidate = uri != null ? uri : host;
        if (isPlaceholder(candidate)) {
            throw new IllegalStateException(
                    "生产环境禁止使用占位符作为 Milvus 服务地址: " + candidate
            );
        }
        String resolvedHost = extractHost(uri, host);
        if (!StringUtils.hasText(resolvedHost) || isLoopbackOrWildcardHost(resolvedHost)) {
            throw new IllegalStateException(
                    "生产环境 Milvus 服务地址严禁指向回环或占位地址: " + candidate
            );
        }
    }

    private static void validateAllowedInternalHosts(List<String> allowedHosts) {
        if (allowedHosts == null || allowedHosts.isEmpty()) {
            return;
        }
        for (String rawEntry : allowedHosts) {
            String entry = AiContextSupport.trimToNull(rawEntry);
            if (entry == null) {
                throw new IllegalStateException(
                        "ateng.solid.ext.ai.allowed-internal-hosts 严禁包含空白条目"
                );
            }
            String lower = entry.toLowerCase(Locale.ROOT);
            if (lower.contains("*") || "0.0.0.0/0".equals(lower) || "::/0".equals(lower)
                    || "0.0.0.0".equals(lower) || "::".equals(lower)) {
                throw new IllegalStateException(
                        "生产环境 ateng.solid.ext.ai.allowed-internal-hosts 严禁配置通配符或全网段放行规则: " + entry
                );
            }
            if (AiEndpointSsrfGuard.isCloudMetadataHostOrCidr(lower)) {
                throw new IllegalStateException(
                        "生产环境 ateng.solid.ext.ai.allowed-internal-hosts 严禁放行云厂商元数据地址或网段: " + entry
                );
            }
        }
    }

    private String readEnvPropertySafe(String key, String label) {
        try {
            return AiContextSupport.trimToNull(environment.getProperty(key));
        } catch (IllegalArgumentException ex) {
            throw new IllegalStateException("生产环境禁止使用未解析占位符作为 " + label, ex);
        }
    }

    private static String extractHost(String uri, String fallbackHost) {
        if (uri == null) {
            return fallbackHost;
        }
        try {
            URI parsed = URI.create(uri);
            if (StringUtils.hasText(parsed.getHost())) {
                return parsed.getHost();
            }
            // 支持 host:port 格式
            if (!uri.contains("://")) {
                URI withScheme = URI.create("http://" + uri);
                return withScheme.getHost();
            }
        } catch (IllegalArgumentException ex) {
            throw new IllegalStateException("ateng.boot.milvus.uri 不是合法 URI: " + uri, ex);
        }
        return fallbackHost;
    }

    private static boolean isLoopbackOrWildcardHost(String rawHost) {
        String host = rawHost.trim().toLowerCase(Locale.ROOT);
        if ("localhost".equals(host) || host.endsWith(".localhost")
                || "127.0.0.1".equals(host) || "0.0.0.0".equals(host)
                || "::1".equals(host) || "[::1]".equals(host)) {
            return true;
        }
        String normalizedIp = host.startsWith("[") && host.endsWith("]")
                ? host.substring(1, host.length() - 1)
                : host;
        if (normalizedIp.contains(":") || normalizedIp.matches("^\\d{1,3}(\\.\\d{1,3}){3}$")) {
            try {
                InetAddress addr = InetAddress.getByName(normalizedIp);
                return addr.isLoopbackAddress() || addr.isAnyLocalAddress()
                        || NetUtil.matchCidr(normalizedIp, "127.0.0.0/8");
            } catch (UnknownHostException ignored) {
                return false;
            }
        }
        return false;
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

    private static boolean isPlaceholder(String value) {
        String upper = value.toUpperCase(Locale.ROOT);
        return value.contains("${")
                || upper.startsWith("YOUR_")
                || upper.contains("CHANGE_ME")
                || upper.contains("PLACEHOLDER");
    }
}
