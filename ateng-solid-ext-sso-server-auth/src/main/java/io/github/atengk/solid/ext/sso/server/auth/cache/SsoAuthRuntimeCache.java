package io.github.atengk.solid.ext.sso.server.auth.cache;

import io.github.atengk.boot.core.code.CommonResultCode;
import io.github.atengk.boot.core.exception.BusinessException;
import io.github.atengk.solid.ext.sso.server.api.dto.SsoClientRuntimeDTO;
import io.github.atengk.solid.ext.sso.server.api.dto.SsoJwkPublicDTO;
import io.github.atengk.solid.ext.sso.server.api.properties.SolidExtSsoServerProperties;
import io.github.atengk.solid.ext.sso.server.api.service.RemoteSsoServerRuntimeService;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.util.CollectionUtils;
import org.springframework.util.StringUtils;

import java.time.Duration;
import java.util.Collections;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicReference;

/**
 * 认证协议切片零私钥运行时短缓存与远程契约定位器。
 * <p>
 * 仅缓存公开客户端元数据、JWKS 公钥与启用客户端规范化 {@code allowed_origins} 白名单，
 * 绝不接触任何 RSA 私钥或客户端密钥哈希；支持 Redis Pub/Sub 瞬时定向驱逐。
 * </p>
 *
 * @author Ateng
 * @since 2026-12-15
 */
@Slf4j
@RequiredArgsConstructor
public class SsoAuthRuntimeCache {

    private static final Duration DEFAULT_TTL = Duration.ofSeconds(30);

    private final ObjectProvider<RemoteSsoServerRuntimeService> runtimeServiceProvider;
    private final ObjectProvider<StringRedisTemplate> redisTemplateProvider;
    private final SolidExtSsoServerProperties properties;

    private final ConcurrentHashMap<String, CacheEntry<SsoClientRuntimeDTO>> clientCache = new ConcurrentHashMap<>();
    private final AtomicReference<CacheEntry<List<SsoJwkPublicDTO>>> jwksCache = new AtomicReference<>();
    private final AtomicReference<CacheEntry<Set<String>>> originsCache = new AtomicReference<>();

    /**
     * 获取必需的零私钥运行时远程服务；缺失时 Fail-Closed 抛出 {@code 503}。
     *
     * @return 运行时服务实例
     */
    public RemoteSsoServerRuntimeService requireRuntimeService() {
        RemoteSsoServerRuntimeService service = runtimeServiceProvider.getIfAvailable();
        if (service == null) {
            throw new BusinessException(
                    CommonResultCode.SERVICE_UNAVAILABLE,
                    "统一身份源存储服务未就绪或跨服务配置不一致"
            );
        }
        return service;
    }

    /**
     * 读取缓存或回源加载客户端公开元数据（不存在或停用时返回 {@code null} 且不缓存空值，防新建立即误判）。
     *
     * @param clientId 客户端标识
     * @return 公开客户端 DTO 或 {@code null}
     */
    public SsoClientRuntimeDTO getClient(String clientId) {
        if (!StringUtils.hasText(clientId)) {
            return null;
        }
        String key = clientId.trim();
        long now = System.currentTimeMillis();
        CacheEntry<SsoClientRuntimeDTO> cached = clientCache.get(key);
        if (cached != null && cached.expiresAtMillis() > now) {
            return cached.value();
        }
        SsoClientRuntimeDTO loaded = requireRuntimeService().getClientByClientId(key);
        if (loaded == null) {
            clientCache.remove(key);
            return null;
        }
        clientCache.put(key, new CacheEntry<>(loaded, now + resolveTtlMillis()));
        return loaded;
    }

    /**
     * 立即淘汰单个客户端的本地公开元数据缓存。
     *
     * @param clientId 客户端标识；为空时清空全部客户端缓存
     */
    public void evictClient(String clientId) {
        if (!StringUtils.hasText(clientId)) {
            clientCache.clear();
            return;
        }
        clientCache.remove(clientId.trim());
    }

    /**
     * 读取缓存或回源加载可用 JWKS 公钥列表（仅含公钥参数，零私钥）。
     *
     * @param forceRefresh 是否强制跳过缓存直接回源
     * @return 公钥清单（无数据时返回空集合）
     */
    public List<SsoJwkPublicDTO> getPublicJwks(boolean forceRefresh) {
        long now = System.currentTimeMillis();
        if (!forceRefresh) {
            CacheEntry<List<SsoJwkPublicDTO>> cached = jwksCache.get();
            if (cached != null && cached.expiresAtMillis() > now) {
                return cached.value();
            }
        }
        List<SsoJwkPublicDTO> loaded = requireRuntimeService().listVerificationPublicJwks();
        List<SsoJwkPublicDTO> snapshot = CollectionUtils.isEmpty(loaded)
                ? Collections.emptyList()
                : List.copyOf(loaded);
        jwksCache.set(new CacheEntry<>(snapshot, now + resolveTtlMillis()));
        return snapshot;
    }

    /**
     * 立即淘汰本地 JWKS 公钥缓存。
     */
    public void evictPublicJwks() {
        jwksCache.set(null);
    }

    /**
     * 获取当前启用客户端 {@code allowed_origins} 并集（优先读 Redis Set 投影，缺失时受控懒回源）。
     *
     * @return 去重后的规范化 Origin 集合（无数据时返回空集合）
     */
    public Set<String> getAllowedOrigins() {
        long now = System.currentTimeMillis();
        CacheEntry<Set<String>> cached = originsCache.get();
        if (cached != null && cached.expiresAtMillis() > now) {
            return cached.value();
        }
        Set<String> resolved = loadOriginsFromRedisOrFallback();
        Set<String> snapshot = CollectionUtils.isEmpty(resolved)
                ? Collections.emptySet()
                : Set.copyOf(resolved);
        originsCache.set(new CacheEntry<>(snapshot, now + resolveTtlMillis()));
        return snapshot;
    }

    /**
     * 立即淘汰本地 CORS 来源白名单缓存。
     */
    public void evictAllowedOrigins() {
        originsCache.set(null);
    }

    private Set<String> loadOriginsFromRedisOrFallback() {
        StringRedisTemplate redisTemplate = redisTemplateProvider.getIfAvailable();
        String redisKey = properties.getCorsOriginsRedisKey();
        if (redisTemplate != null && StringUtils.hasText(redisKey)) {
            try {
                Boolean exists = redisTemplate.hasKey(redisKey);
                if (Boolean.TRUE.equals(exists)) {
                    Set<String> members = redisTemplate.opsForSet().members(redisKey);
                    return normalizeOrigins(members);
                }
            } catch (RuntimeException ex) {
                log.warn("读取 SSO CORS 来源 Redis Set 失败，回退至运行时契约查询: key={}", redisKey, ex);
            }
        }
        try {
            List<String> origins = requireRuntimeService().listAllEnabledAllowedOrigins();
            return normalizeOrigins(origins);
        } catch (RuntimeException ex) {
            log.warn("懒回源加载 SSO CORS 来源并集失败，保持 Fail-Closed 空集合", ex);
            return Collections.emptySet();
        }
    }

    private static Set<String> normalizeOrigins(Iterable<String> raw) {
        if (raw == null) {
            return Collections.emptySet();
        }
        Set<String> normalized = new LinkedHashSet<>();
        for (String item : raw) {
            if (StringUtils.hasText(item)) {
                normalized.add(trimTrailingSlashes(item.trim()));
            }
        }
        return normalized.isEmpty() ? Collections.emptySet() : normalized;
    }

    private static String trimTrailingSlashes(String value) {
        String result = value;
        while (result.endsWith("/")) {
            result = result.substring(0, result.length() - 1);
        }
        return result;
    }

    private long resolveTtlMillis() {
        Duration ttl = properties.getRuntimeCacheTtl();
        if (ttl == null || ttl.isZero() || ttl.isNegative()) {
            return DEFAULT_TTL.toMillis();
        }
        return Math.max(1_000L, ttl.toMillis());
    }

    private record CacheEntry<T>(T value, long expiresAtMillis) {
    }
}
