package io.github.atengk.solid.ext.portal.cache;

import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import io.github.atengk.boot.core.context.TenantContextHolder;
import io.github.atengk.boot.core.util.JsonUtil;
import io.github.atengk.solid.ext.portal.entity.ExtPortalSiteDomain;
import io.github.atengk.solid.ext.portal.mapper.ExtPortalSiteDomainMapper;
import io.github.atengk.solid.ext.portal.properties.SolidExtPortalProperties;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.util.StringUtils;

import java.time.Duration;
import java.util.Iterator;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

/**
 * 门户域名映射两级缓存（L1 有界短 TTL + L2 Redis + 负缓存哨兵）与 Redis Pub/Sub 集群热驱逐协调服务（零 Servlet 依赖）。
 * <p>
 * 仅缓存 {@code normalizedDomain -> (siteId, tenantId)} 静态绑定关系，
 * <strong>严禁缓存租户可用态、套餐授权状态或站点维护态</strong>，确保停用/失权租户毫秒级截断。
 * </p>
 *
 * @author Ateng
 * @since 2026-12-31
 */
@Slf4j
public class PortalSiteCacheService {

    /**
     * Redis Pub/Sub 集群缓存热驱逐频道
     */
    public static final String CACHE_EVICT_CHANNEL = "solid:ext:portal:cache-evict";

    private static final String REDIS_DOMAIN_KEY_PREFIX = "portal:domain:";
    private static final String NEGATIVE_SENTINEL = "__NONE__";
    private static final String EVICT_KIND_DOMAIN = "DOMAIN";
    private static final String EVICT_KIND_ALL = "ALL";
    private static final int MAX_LOCAL_ENTRIES = 8_192;

    private final ExtPortalSiteDomainMapper domainMapper;
    private final SolidExtPortalProperties properties;
    private final ObjectProvider<StringRedisTemplate> redisTemplateProvider;
    private final String nodeId = UUID.randomUUID().toString();
    private final ConcurrentHashMap<String, LocalCacheEntry> domainL1Cache = new ConcurrentHashMap<>();

    public PortalSiteCacheService(
            ExtPortalSiteDomainMapper domainMapper,
            SolidExtPortalProperties properties,
            ObjectProvider<StringRedisTemplate> redisTemplateProvider
    ) {
        this.domainMapper = domainMapper;
        this.properties = properties;
        this.redisTemplateProvider = redisTemplateProvider;
    }

    /**
     * 根据规范化外网主机名反查已启用的域名映射（L1 ➔ L2 ➔ DB 忽略租户查询），未绑定返回 {@code null}。
     *
     * @param normalizedHost 规范化小写主机名
     * @return 命中的站点与租户绑定摘要，未绑定返回 {@code null}
     */
    public DomainBinding lookupDomainBinding(String normalizedHost) {
        if (!StringUtils.hasText(normalizedHost)) {
            return null;
        }
        String key = normalizedHost.trim();
        long now = System.currentTimeMillis();

        // 1. 优先命中本机 L1 缓存（含负缓存哨兵）
        LocalCacheEntry localEntry = domainL1Cache.get(key);
        if (localEntry != null) {
            if (localEntry.expireAtMillis() > now) {
                return localEntry.binding();
            }
            domainL1Cache.remove(key, localEntry);
        }

        // 2. 尝试读取 Redis L2 缓存
        StringRedisTemplate redis = getRedis();
        String redisKey = REDIS_DOMAIN_KEY_PREFIX + key;
        if (redis != null) {
            try {
                String cachedJson = redis.opsForValue().get(redisKey);
                if (NEGATIVE_SENTINEL.equals(cachedJson)) {
                    putLocal(key, null, negativeTtlMillis());
                    return null;
                }
                if (StringUtils.hasText(cachedJson)) {
                    DomainBinding parsed = JsonUtil.parseObject(cachedJson, DomainBinding.class);
                    if (parsed != null && parsed.siteId() != null && parsed.tenantId() != null) {
                        putLocal(key, parsed, domainL1TtlMillis());
                        return parsed;
                    }
                }
            } catch (RuntimeException ex) {
                log.warn("读取门户域名 L2 缓存异常，降级回源数据库: host={}, msg={}", key, ex.getMessage());
            }
        }

        // 3. 经无租户闭包回源查询启用态域名映射表
        ExtPortalSiteDomain record = TenantContextHolder.runWithoutTenant(() ->
                domainMapper.selectOne(Wrappers.<ExtPortalSiteDomain>lambdaQuery()
                        .eq(ExtPortalSiteDomain::getDomain, key)
                        .eq(ExtPortalSiteDomain::getStatus, 1)
                        .last("LIMIT 1"))
        );
        if (record == null || record.getSiteId() == null || record.getTenantId() == null) {
            writeNegativeCache(redis, redisKey, key);
            return null;
        }
        DomainBinding binding = new DomainBinding(record.getSiteId(), record.getTenantId(), record.getDomain());
        writePositiveCache(redis, redisKey, key, binding);
        return binding;
    }

    /**
     * 在当前事务提交后驱逐指定域名的 L2/L1 缓存并经 Redis Pub/Sub 广播至全集群；无活跃事务时立即执行。
     *
     * @param normalizedDomain 待驱逐的规范化小写域名
     */
    public void evictDomainAfterCommit(String normalizedDomain) {
        if (!StringUtils.hasText(normalizedDomain)) {
            return;
        }
        String key = normalizedDomain.trim();
        runAfterCommit(() -> {
            domainL1Cache.remove(key);
            StringRedisTemplate redis = getRedis();
            if (redis != null) {
                try {
                    redis.delete(REDIS_DOMAIN_KEY_PREFIX + key);
                    String payload = JsonUtil.toJsonString(new EvictMessage(nodeId, EVICT_KIND_DOMAIN, key));
                    redis.convertAndSend(CACHE_EVICT_CHANNEL, payload);
                } catch (RuntimeException ex) {
                    log.warn("驱逐门户域名 L2 缓存或广播失效失败: domain={}, msg={}", key, ex.getMessage());
                }
            }
        });
    }

    /**
     * 事务提交后广播全量清理本机域名映射缓存（用于站点批量调整等低频场景）。
     */
    public void evictAllLocalAfterCommit() {
        runAfterCommit(() -> {
            domainL1Cache.clear();
            StringRedisTemplate redis = getRedis();
            if (redis != null) {
                try {
                    String payload = JsonUtil.toJsonString(new EvictMessage(nodeId, EVICT_KIND_ALL, "*"));
                    redis.convertAndSend(CACHE_EVICT_CHANNEL, payload);
                } catch (RuntimeException ex) {
                    log.warn("广播门户全量 L1 失效失败: msg={}", ex.getMessage());
                }
            }
        });
    }

    /**
     * 处理来自 Redis Pub/Sub 的集群失效消息（自动忽略本节点自身广播）。
     *
     * @param rawPayload JSON 消息体
     */
    public void handleEvictMessage(String rawPayload) {
        if (!StringUtils.hasText(rawPayload)) {
            return;
        }
        try {
            EvictMessage msg = JsonUtil.parseObject(rawPayload, EvictMessage.class);
            if (msg == null || nodeId.equals(msg.originNodeId())) {
                return;
            }
            if (EVICT_KIND_ALL.equals(msg.kind())) {
                domainL1Cache.clear();
            } else if (EVICT_KIND_DOMAIN.equals(msg.kind()) && StringUtils.hasText(msg.target())) {
                domainL1Cache.remove(msg.target().trim());
            }
        } catch (RuntimeException ex) {
            log.warn("解析门户缓存 Pub/Sub 失效消息失败: {}", ex.getMessage());
        }
    }

    /**
     * 在当前事务提交后执行回调；若当前无活跃事务则立即执行。
     *
     * @param action 回调动作
     */
    public void runAfterCommit(Runnable action) {
        if (action == null) {
            return;
        }
        if (TransactionSynchronizationManager.isSynchronizationActive()
                && TransactionSynchronizationManager.isActualTransactionActive()) {
            TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
                @Override
                public void afterCommit() {
                    action.run();
                }
            });
            return;
        }
        action.run();
    }

    private void writePositiveCache(StringRedisTemplate redis, String redisKey, String localKey, DomainBinding binding) {
        putLocal(localKey, binding, domainL1TtlMillis());
        if (redis != null) {
            try {
                redis.opsForValue().set(redisKey, JsonUtil.toJsonString(binding), domainL2Ttl());
            } catch (RuntimeException ex) {
                log.warn("写入门户域名 L2 缓存失败: host={}, msg={}", localKey, ex.getMessage());
            }
        }
    }

    private void writeNegativeCache(StringRedisTemplate redis, String redisKey, String localKey) {
        putLocal(localKey, null, negativeTtlMillis());
        if (redis != null) {
            try {
                redis.opsForValue().set(redisKey, NEGATIVE_SENTINEL, negativeTtl());
            } catch (RuntimeException ex) {
                log.warn("写入门户未绑定域名负缓存失败: host={}, msg={}", localKey, ex.getMessage());
            }
        }
    }

    private void putLocal(String key, DomainBinding binding, long ttlMillis) {
        if (ttlMillis <= 0L) {
            return;
        }
        if (domainL1Cache.size() >= MAX_LOCAL_ENTRIES) {
            pruneLocalCache();
        }
        domainL1Cache.put(key, new LocalCacheEntry(binding, System.currentTimeMillis() + ttlMillis));
    }

    private void pruneLocalCache() {
        long now = System.currentTimeMillis();
        Iterator<Map.Entry<String, LocalCacheEntry>> iterator = domainL1Cache.entrySet().iterator();
        int removed = 0;
        while (iterator.hasNext()) {
            Map.Entry<String, LocalCacheEntry> entry = iterator.next();
            if (entry.getValue().expireAtMillis() <= now) {
                iterator.remove();
                removed++;
            }
        }
        if (domainL1Cache.size() >= MAX_LOCAL_ENTRIES && removed == 0) {
            domainL1Cache.clear();
        }
    }

    private StringRedisTemplate getRedis() {
        return redisTemplateProvider != null ? redisTemplateProvider.getIfAvailable() : null;
    }

    private long domainL1TtlMillis() {
        Duration d = properties != null && properties.getDomainCacheL1Ttl() != null
                ? properties.getDomainCacheL1Ttl()
                : Duration.ofSeconds(30);
        return Math.max(0L, d.toMillis());
    }

    private Duration domainL2Ttl() {
        Duration d = properties != null && properties.getDomainCacheL2Ttl() != null
                ? properties.getDomainCacheL2Ttl()
                : Duration.ofMinutes(10);
        return d.isNegative() || d.isZero() ? Duration.ofMinutes(10) : d;
    }

    private Duration negativeTtl() {
        Duration d = properties != null && properties.getNegativeCacheTtl() != null
                ? properties.getNegativeCacheTtl()
                : Duration.ofSeconds(60);
        return d.isNegative() || d.isZero() ? Duration.ofSeconds(60) : d;
    }

    private long negativeTtlMillis() {
        return Math.max(0L, negativeTtl().toMillis());
    }

    /**
     * 规范化域名对应的站点与租户静态绑定摘要。
     *
     * @param siteId   站点主键
     * @param tenantId 归属租户主键
     * @param domain   规范化域名
     */
    public record DomainBinding(Long siteId, Long tenantId, String domain) {
    }

    private record LocalCacheEntry(DomainBinding binding, long expireAtMillis) {
    }

    private record EvictMessage(String originNodeId, String kind, String target) {
    }
}
