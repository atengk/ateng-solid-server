package io.github.atengk.solid.cloud.gateway.config;

import io.github.atengk.cloud.gateway.model.GatewayCorsPolicy;
import io.github.atengk.cloud.gateway.spi.ReactiveCorsOriginProvider;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.boot.context.properties.bind.Bindable;
import org.springframework.boot.context.properties.bind.Binder;
import org.springframework.core.Ordered;
import org.springframework.core.env.Environment;
import org.springframework.data.redis.core.ReactiveStringRedisTemplate;
import org.springframework.stereotype.Component;
import org.springframework.util.CollectionUtils;
import org.springframework.util.StringUtils;
import org.springframework.web.server.ServerWebExchange;
import reactor.core.publisher.Mono;

import java.time.Duration;
import java.util.Collections;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.concurrent.atomic.AtomicReference;

/**
 * 统一身份源 Cloud 网关路径级动态 CORS 策略提供者（消费网关底座 {@code C21} {@link ReactiveCorsOriginProvider} 扩展点）。
 * <p>
 * 仅接管 5 个标准 OIDC/OAuth2 跨源端点：{@code /.well-known/*} 返回公开只读策略；
 * {@code /oauth2/{token,userinfo,revoke}} 异步读取响应式 Redis Set 投影并严格保持 {@code allowCredentials=false}，
 * 未命中或无缓存一律 Fail-Closed 返回 {@link GatewayCorsPolicy#deny()}（HTTP {@code 403}），绝不退让 {@code globalcors}；
 * 其余所有路径（含 {@code /admin/**}）一律返回 {@link Mono#empty()} 透传。
 * </p>
 *
 * @author Ateng
 * @since 2026-12-15
 */
@Component
public class SsoServerGatewayCorsOriginProvider implements ReactiveCorsOriginProvider, Ordered {

    static final String DEFAULT_CORS_ORIGINS_REDIS_KEY = "solid:ext:sso-server:cors:origins";
    static final String PROP_ALLOWED_CUSTOM_SCHEMES = "ateng.solid.ext.sso-server.allowed-custom-schemes";
    private static final String PROP_CORS_ORIGINS_REDIS_KEY = "ateng.solid.ext.sso-server.cors-origins-redis-key";
    private static final long CACHE_TTL_MILLIS = 10_000L;
    private static final Duration CORS_MAX_AGE = Duration.ofSeconds(600);

    private static final Set<String> PUBLIC_READ_ONLY_PATHS = Set.of(
            "/.well-known/openid-configuration",
            "/.well-known/jwks.json"
    );
    private static final Set<String> DYNAMIC_CLIENT_ORIGIN_PATHS = Set.of(
            "/oauth2/token",
            "/oauth2/userinfo",
            "/oauth2/revoke"
    );

    private final ObjectProvider<ReactiveStringRedisTemplate> redisTemplateProvider;
    private final Environment environment;
    private final AtomicReference<CachedOrigins> localCache = new AtomicReference<>();

    /**
     * 构造网关动态路径级 CORS 策略提供者。
     *
     * @param redisTemplateProvider 可选响应式 Redis 字符串模板提供者
     * @param environment           Spring 环境配置
     */
    public SsoServerGatewayCorsOriginProvider(
            ObjectProvider<ReactiveStringRedisTemplate> redisTemplateProvider,
            Environment environment
    ) {
        this.redisTemplateProvider = redisTemplateProvider;
        this.environment = environment;
    }

    @Override
    public int getOrder() {
        return -100;
    }

    @Override
    public Mono<GatewayCorsPolicy> resolve(ServerWebExchange exchange) {
        if (exchange == null || exchange.getRequest() == null) {
            return Mono.empty();
        }
        String path = exchange.getRequest().getPath().value();
        if (PUBLIC_READ_ONLY_PATHS.contains(path)) {
            return Mono.just(GatewayCorsPolicy.publicReadOnly(CORS_MAX_AGE));
        }
        if (!DYNAMIC_CLIENT_ORIGIN_PATHS.contains(path)) {
            return Mono.empty();
        }
        return resolveDynamicClientPolicy();
    }

    private Mono<GatewayCorsPolicy> resolveDynamicClientPolicy() {
        Set<String> allowedCustomSchemes = resolveAllowedCustomSchemes();
        long now = System.currentTimeMillis();
        CachedOrigins cached = localCache.get();
        if (cached != null && cached.expiresAtMillis() > now) {
            return Mono.just(buildPolicy(cached.origins(), allowedCustomSchemes));
        }
        ReactiveStringRedisTemplate redisTemplate = redisTemplateProvider.getIfAvailable();
        if (redisTemplate == null) {
            return Mono.just(GatewayCorsPolicy.deny());
        }
        String redisKey = resolveRedisKey();
        return redisTemplate.opsForSet().members(redisKey)
                .filter(StringUtils::hasText)
                .map(SsoServerGatewayCorsOriginProvider::trimTrailingSlashes)
                .collectList()
                .map(list -> {
                    Set<String> origins = Set.copyOf(new LinkedHashSet<>(list));
                    localCache.set(new CachedOrigins(origins, System.currentTimeMillis() + CACHE_TTL_MILLIS));
                    return buildPolicy(origins, allowedCustomSchemes);
                })
                .onErrorReturn(GatewayCorsPolicy.deny());
    }

    private String resolveRedisKey() {
        if (environment == null) {
            return DEFAULT_CORS_ORIGINS_REDIS_KEY;
        }
        String configured = environment.getProperty(PROP_CORS_ORIGINS_REDIS_KEY);
        return StringUtils.hasText(configured) ? configured.trim() : DEFAULT_CORS_ORIGINS_REDIS_KEY;
    }

    /**
     * 解析并过滤受控自定义协议白名单（与单体端 {@code ateng.solid.ext.sso-server.allowed-custom-schemes} 同源，
     * 剔除标准 Web 协议、RFC 3986 非法语法及 23 项永久高危协议，保持默认空集合 Fail-Closed）。
     *
     * @return 经净化的小写自定义协议白名单集合
     */
    Set<String> resolveAllowedCustomSchemes() {
        if (environment == null) {
            return Collections.emptySet();
        }
        List<String> rawValues = null;
        try {
            rawValues = Binder.get(environment)
                    .bind(PROP_ALLOWED_CUSTOM_SCHEMES, Bindable.listOf(String.class))
                    .orElse(null);
        } catch (Exception ignored) {
            // 降级按原始字符串解析（兼容逗号分隔环境变量）
        }
        if (CollectionUtils.isEmpty(rawValues)) {
            String rawProperty = environment.getProperty(PROP_ALLOWED_CUSTOM_SCHEMES);
            if (!StringUtils.hasText(rawProperty)) {
                return Collections.emptySet();
            }
            rawValues = List.of(rawProperty);
        }
        Set<String> sanitized = new LinkedHashSet<>();
        for (String entry : rawValues) {
            if (!StringUtils.hasText(entry)) {
                continue;
            }
            for (String segment : entry.split(",", -1)) {
                if (!StringUtils.hasText(segment)) {
                    continue;
                }
                String scheme = segment.trim().toLowerCase(Locale.ROOT);
                if ("http".equals(scheme) || "https".equals(scheme)) {
                    continue;
                }
                if (GatewayCorsPolicy.isValidSchemeSyntax(scheme) && !GatewayCorsPolicy.isForbiddenScheme(scheme)) {
                    sanitized.add(scheme);
                }
            }
        }
        return sanitized.isEmpty() ? Collections.emptySet() : Collections.unmodifiableSet(sanitized);
    }

    private static GatewayCorsPolicy buildPolicy(Set<String> origins, Set<String> allowedCustomSchemes) {
        if (origins == null || origins.isEmpty()) {
            return GatewayCorsPolicy.deny();
        }
        // 按当前受控自定义 Scheme 白名单逐条预归一化并剔除未放行/高危来源，防止单条脏缓存导致合法 HTTPS 来源整体降级拒绝
        Set<String> validOrigins = new LinkedHashSet<>();
        for (String origin : origins) {
            String normalized = GatewayCorsPolicy.normalizeConfiguredOrigin(origin, allowedCustomSchemes);
            if (normalized != null) {
                validOrigins.add(normalized);
            }
        }
        if (validOrigins.isEmpty()) {
            return GatewayCorsPolicy.deny();
        }
        return GatewayCorsPolicy.builder()
                .allowedCustomSchemes(allowedCustomSchemes)
                .allowedOrigins(validOrigins)
                .allowedMethods(List.of("GET", "POST", "OPTIONS"))
                .allowedHeaders(List.of("Authorization", "Content-Type"))
                .allowCredentials(false)
                .maxAge(CORS_MAX_AGE)
                .build();
    }

    private static String trimTrailingSlashes(String raw) {
        String result = raw.trim();
        while (result.endsWith("/")) {
            result = result.substring(0, result.length() - 1);
        }
        return result;
    }

    private record CachedOrigins(Set<String> origins, long expiresAtMillis) {
    }
}
