package io.github.atengk.solid.ext.job.guard;

import io.github.atengk.job.transport.http.protocol.WorkerAuthMode;
import io.github.atengk.job.worker.spring.autoconfigure.AtengJobWorkerProperties;
import io.github.atengk.solid.ext.job.properties.SolidExtJobProperties;
import lombok.RequiredArgsConstructor;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.SmartInitializingSingleton;
import org.springframework.core.env.Environment;
import org.springframework.util.StringUtils;

import java.net.URI;
import java.util.List;
import java.util.Locale;

/**
 * 分布式任务调度扩展（{@code ext-job}）生产环境启动期 Fail-Fast 安全守卫。
 * <p>
 * 仅在扩展启用且激活生产 Profile（{@code prod} / {@code production} / {@code prod-*} / {@code prod_*}）时生效，
 * 强制核验四项不可降级的生产安全基线（ADR-0033）：
 * 1. 外置 {@code ateng-job-server} 地址清单非空且全部为合法 {@code http(s)://} 地址；
 * 2. 禁止 {@code NONE} 裸机机器鉴权，强制 {@code HMAC_SHA256} 或 {@code STATIC_TOKEN} 且对应密钥长度不少于 16 位；
 * 3. 受权控制台 BFF 代理共享密钥（{@code console.proxy-shared-secret}）非空且长度不少于 16 位；
 * 4. 禁止在生产环境开启内置演示任务处理器（{@code demo-handlers-enabled=true}）。
 * </p>
 *
 * @author Ateng
 * @since 2027-01-01
 */
@RequiredArgsConstructor
public class ExtJobProdFailFastGuard implements SmartInitializingSingleton {

    /**
     * 生产环境机器鉴权密钥与代理共享密钥最小长度要求（字节/字符下限）
     */
    public static final int MIN_SECRET_LENGTH = 16;

    private final SolidExtJobProperties properties;
    private final Environment environment;
    private final ObjectProvider<AtengJobWorkerProperties> workerPropertiesProvider;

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

        // 1. 双模式通用守卫：禁止生产环境暴露演示任务处理器
        if (properties.isDemoHandlersEnabled()) {
            throw new IllegalStateException(
                    "生产环境启用 ext-job 严禁开启 ateng.solid.ext.job.demo-handlers-enabled=true"
            );
        }

        // 内嵌模式复用宿主数据源与进程内 Sa-Token 鉴权桥接，无需外置地址、机器签名密钥或代理共享密钥
        if (properties.isEmbeddedMode()) {
            return;
        }

        // 2. 远程模式强制核验外置调度中心地址合法性
        validateServerUrls();

        // 3. 远程模式强制核验远程执行器机器鉴权非 NONE 且密钥强度达标
        validateWorkerAuth();

        // 4. 远程模式强制核验受权控制台 BFF 代理共享密钥强度达标
        validateConsoleProxySecret();
    }

    private void validateServerUrls() {
        List<String> urls = properties.resolveServerUrls();
        if (urls.isEmpty()) {
            AtengJobWorkerProperties workerProps = workerPropertiesProvider != null
                    ? workerPropertiesProvider.getIfAvailable()
                    : null;
            if (workerProps != null && workerProps.getRemote() != null && workerProps.getRemote().getServerUrls() != null) {
                urls = workerProps.getRemote().getServerUrls().stream()
                        .filter(StringUtils::hasText)
                        .map(String::trim)
                        .toList();
            }
        }
        if (urls.isEmpty()) {
            throw new IllegalStateException(
                    "生产环境启用 ext-job 必须配置非空 ateng.solid.ext.job.server-urls"
            );
        }
        for (String rawUrl : urls) {
            validateHttpBaseUrl(rawUrl, "ateng.solid.ext.job.server-urls");
        }
        String upstreamOverride = properties.getConsole() != null
                ? properties.getConsole().getUpstreamUrl()
                : null;
        if (StringUtils.hasText(upstreamOverride)) {
            validateHttpBaseUrl(upstreamOverride.trim(), "ateng.solid.ext.job.console.upstream-url");
        }
    }

    private void validateWorkerAuth() {
        AtengJobWorkerProperties workerProps = workerPropertiesProvider != null
                ? workerPropertiesProvider.getIfAvailable()
                : null;
        WorkerAuthMode effectiveMode = properties.getWorkerAuthMode();
        if (workerProps != null && workerProps.getRemote() != null && workerProps.getRemote().getAuth() != null
                && workerProps.getRemote().getAuth().getMode() != null) {
            effectiveMode = workerProps.getRemote().getAuth().getMode();
        }
        if (effectiveMode == null || effectiveMode == WorkerAuthMode.NONE) {
            throw new IllegalStateException(
                    "生产环境启用 ext-job 严禁使用 worker-auth-mode=NONE，请配置 HMAC_SHA256 或 STATIC_TOKEN"
            );
        }

        if (effectiveMode == WorkerAuthMode.HMAC_SHA256) {
            String secret = resolveEffectiveHmacSecret(workerProps);
            if (!StringUtils.hasText(secret) || secret.trim().length() < MIN_SECRET_LENGTH) {
                throw new IllegalStateException(
                        "生产环境启用 ext-job 且使用 HMAC_SHA256 时，机器签名密钥长度必须不少于 "
                                + MIN_SECRET_LENGTH + " 个字符"
                );
            }
            return;
        }

        if (effectiveMode == WorkerAuthMode.STATIC_TOKEN) {
            String token = resolveEffectiveStaticToken(workerProps);
            if (!StringUtils.hasText(token) || token.trim().length() < MIN_SECRET_LENGTH) {
                throw new IllegalStateException(
                        "生产环境启用 ext-job 且使用 STATIC_TOKEN 时，静态机器令牌长度必须不少于 "
                                + MIN_SECRET_LENGTH + " 个字符"
                );
            }
        }
    }

    private void validateConsoleProxySecret() {
        SolidExtJobProperties.ConsoleProperties console = properties.getConsole();
        String proxySecret = console != null ? console.getProxySharedSecret() : null;
        if (!StringUtils.hasText(proxySecret) || proxySecret.trim().length() < MIN_SECRET_LENGTH) {
            throw new IllegalStateException(
                    "生产环境启用 ext-job 必须配置长度不少于 " + MIN_SECRET_LENGTH
                            + " 个字符的 ateng.solid.ext.job.console.proxy-shared-secret"
            );
        }
    }

    private String resolveEffectiveHmacSecret(AtengJobWorkerProperties workerProps) {
        if (StringUtils.hasText(properties.getWorkerHmacSecret())) {
            return properties.getWorkerHmacSecret();
        }
        if (workerProps == null || workerProps.getRemote() == null
                || workerProps.getRemote().getAuth() == null
                || workerProps.getRemote().getAuth().getHmac() == null) {
            return null;
        }
        AtengJobWorkerProperties.Hmac hmac = workerProps.getRemote().getAuth().getHmac();
        if (StringUtils.hasText(hmac.getSecret())) {
            return hmac.getSecret();
        }
        if (StringUtils.hasText(hmac.getGlobalSecret())) {
            return hmac.getGlobalSecret();
        }
        String group = properties.resolveEffectiveWorkerGroup();
        return hmac.getGroupSecrets() != null ? hmac.getGroupSecrets().get(group) : null;
    }

    private String resolveEffectiveStaticToken(AtengJobWorkerProperties workerProps) {
        if (StringUtils.hasText(properties.getWorkerStaticToken())) {
            return properties.getWorkerStaticToken();
        }
        if (workerProps == null || workerProps.getRemote() == null
                || workerProps.getRemote().getAuth() == null) {
            return null;
        }
        return workerProps.getRemote().getAuth().getStaticToken();
    }

    private static void validateHttpBaseUrl(String rawUrl, String propertyName) {
        URI uri;
        try {
            uri = URI.create(rawUrl);
        } catch (IllegalArgumentException ex) {
            throw new IllegalStateException("生产环境 " + propertyName + " 格式不合法: " + rawUrl, ex);
        }
        String scheme = uri.getScheme();
        if ((!"http".equalsIgnoreCase(scheme) && !"https".equalsIgnoreCase(scheme))
                || !StringUtils.hasText(uri.getHost())
                || uri.getRawQuery() != null
                || uri.getRawFragment() != null) {
            throw new IllegalStateException(
                    "生产环境 " + propertyName + " 必须为不含查询串的合法 http(s):// 服务地址: " + rawUrl
            );
        }
    }

    /**
     * 判断当前环境是否激活生产 Profile（兼容 {@code prod} / {@code production} / {@code prod-*} / {@code prod_*}）。
     *
     * @param env Spring 环境对象
     * @return 激活生产 Profile 时返回 {@code true}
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
