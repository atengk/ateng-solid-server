package io.github.atengk.solid.ext.portal.cache;

import io.github.atengk.boot.core.context.TenantContextHolder;
import io.github.atengk.solid.ext.portal.mapper.ExtPortalDownloadMapper;
import io.github.atengk.solid.ext.portal.mapper.ExtPortalEntryMapper;
import jakarta.annotation.PreDestroy;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.data.redis.core.StringRedisTemplate;

import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicLong;

/**
 * 门户公开内容阅读数与资料下载数异步累加及每 60 秒批量回库引擎（零直写 DB 击穿缓存，零 Servlet 依赖）。
 * <p>
 * 优先走 Redis Hash 桶（{@code portal:counter:entry:{tenantId}} / {@code portal:counter:download:{tenantId}}），
 * 单机无 Redis 时自动降级至有界进程内并发桶累加，定时批量刷库并在容器销毁时尽力兜底回写一次。
 * </p>
 *
 * @author Ateng
 * @since 2026-12-31
 */
@Slf4j
public class PortalCounterService {

    private static final String ENTRY_HASH_PREFIX = "portal:counter:entry:";
    private static final String ENTRY_TENANTS_KEY = "portal:counter:entry:tenants";
    private static final String DOWNLOAD_HASH_PREFIX = "portal:counter:download:";
    private static final String DOWNLOAD_TENANTS_KEY = "portal:counter:download:tenants";
    private static final int MAX_LOCAL_KEYS_PER_TENANT = 16_384;

    private final ExtPortalEntryMapper entryMapper;
    private final ExtPortalDownloadMapper downloadMapper;
    private final ObjectProvider<StringRedisTemplate> redisTemplateProvider;

    private final ConcurrentHashMap<Long, ConcurrentHashMap<Long, AtomicLong>> localEntryCounters = new ConcurrentHashMap<>();
    private final ConcurrentHashMap<Long, ConcurrentHashMap<Long, AtomicLong>> localDownloadCounters = new ConcurrentHashMap<>();

    public PortalCounterService(
            ExtPortalEntryMapper entryMapper,
            ExtPortalDownloadMapper downloadMapper,
            ObjectProvider<StringRedisTemplate> redisTemplateProvider
    ) {
        this.entryMapper = entryMapper;
        this.downloadMapper = downloadMapper;
        this.redisTemplateProvider = redisTemplateProvider;
    }

    /**
     * 异步累加单条公开内容的阅读量（仅用于正常公开读，草稿预览态严禁调用）。
     *
     * @param tenantId 目标租户主键
     * @param entryId  内容条目主键
     */
    public void recordEntryView(Long tenantId, Long entryId) {
        if (tenantId == null || entryId == null) {
            return;
        }
        StringRedisTemplate redis = getRedis();
        if (redis != null) {
            try {
                redis.opsForHash().increment(ENTRY_HASH_PREFIX + tenantId, String.valueOf(entryId), 1L);
                redis.opsForSet().add(ENTRY_TENANTS_KEY, String.valueOf(tenantId));
                return;
            } catch (RuntimeException ex) {
                log.warn("累加门户内容阅读数至 Redis 失败，降级使用本机内存桶: entryId={}, msg={}", entryId, ex.getMessage());
            }
        }
        incrementLocal(localEntryCounters, tenantId, entryId);
    }

    /**
     * 异步累加单条公开资料的下载量（供资料下载接口经 60 秒同 IP 去重后调用）。
     *
     * @param tenantId   目标租户主键
     * @param downloadId 公开资料主键
     */
    public void recordDownloadCount(Long tenantId, Long downloadId) {
        if (tenantId == null || downloadId == null) {
            return;
        }
        StringRedisTemplate redis = getRedis();
        if (redis != null) {
            try {
                redis.opsForHash().increment(DOWNLOAD_HASH_PREFIX + tenantId, String.valueOf(downloadId), 1L);
                redis.opsForSet().add(DOWNLOAD_TENANTS_KEY, String.valueOf(tenantId));
                return;
            } catch (RuntimeException ex) {
                log.warn("累加门户资料下载数至 Redis 失败，降级使用本机内存桶: downloadId={}, msg={}", downloadId, ex.getMessage());
            }
        }
        incrementLocal(localDownloadCounters, tenantId, downloadId);
    }

    /**
     * 批量将 Redis 桶与本机降级桶中的阅读量与下载量增量原子刷回数据库。
     *
     * @return 本轮成功回写的条目/资料汇总增量数
     */
    public long flushAllCounters() {
        long flushed = 0L;
        flushed += flushRedisCounters(ENTRY_TENANTS_KEY, ENTRY_HASH_PREFIX, true);
        flushed += flushRedisCounters(DOWNLOAD_TENANTS_KEY, DOWNLOAD_HASH_PREFIX, false);
        flushed += flushLocalCounters(localEntryCounters, true);
        flushed += flushLocalCounters(localDownloadCounters, false);
        return flushed;
    }

    /**
     * 容器关闭时尽力兜底刷回内存与 Redis 中的剩余计数增量。
     */
    @PreDestroy
    public void flushOnShutdown() {
        try {
            flushAllCounters();
        } catch (RuntimeException ex) {
            log.warn("门户异步计数引擎停机兜底刷库异常（已忽略）: {}", ex.getMessage());
        }
    }

    private long flushRedisCounters(String tenantsKey, String hashPrefix, boolean entryMode) {
        StringRedisTemplate redis = getRedis();
        if (redis == null) {
            return 0L;
        }
        Set<String> rawTenants;
        try {
            rawTenants = redis.opsForSet().members(tenantsKey);
        } catch (RuntimeException ex) {
            log.warn("读取门户异步计数 Redis 租户集合失败: key={}, msg={}", tenantsKey, ex.getMessage());
            return 0L;
        }
        if (rawTenants == null || rawTenants.isEmpty()) {
            return 0L;
        }

        long totalFlushed = 0L;
        for (String rawTenantId : rawTenants) {
            Long tenantId = parsePositiveOrZeroLong(rawTenantId);
            if (tenantId == null) {
                continue;
            }
            String hashKey = hashPrefix + tenantId;
            Map<Object, Object> entries;
            try {
                entries = redis.opsForHash().entries(hashKey);
            } catch (RuntimeException ex) {
                log.warn("读取门户异步计数 Redis Hash 失败: key={}, msg={}", hashKey, ex.getMessage());
                continue;
            }
            if (entries == null || entries.isEmpty()) {
                redis.opsForSet().remove(tenantsKey, rawTenantId);
                continue;
            }
            for (Map.Entry<Object, Object> item : entries.entrySet()) {
                Long bizId = parsePositiveOrZeroLong(String.valueOf(item.getKey()));
                Long delta = parsePositiveOrZeroLong(String.valueOf(item.getValue()));
                if (bizId == null || delta == null || delta <= 0L) {
                    continue;
                }
                try {
                    // 先原子扣减当前快照值，再写库；若并发期间有新写入，差额会安全留在 Redis 下轮回写
                    Long remaining = redis.opsForHash().increment(hashKey, String.valueOf(bizId), -delta);
                    if (remaining != null && remaining <= 0L) {
                        redis.opsForHash().delete(hashKey, String.valueOf(bizId));
                    }
                    persistDelta(tenantId, bizId, delta, entryMode);
                    totalFlushed += delta;
                } catch (RuntimeException ex) {
                    log.warn("门户异步计数回库异常，回补增量待下轮重试: tenantId={}, bizId={}, delta={}, msg={}",
                            tenantId, bizId, delta, ex.getMessage());
                    try {
                        redis.opsForHash().increment(hashKey, String.valueOf(bizId), delta);
                    } catch (RuntimeException ignored) {
                        // 回补失败时仅记录告警，不中断其余租户刷新
                    }
                }
            }
        }
        return totalFlushed;
    }

    private long flushLocalCounters(
            ConcurrentHashMap<Long, ConcurrentHashMap<Long, AtomicLong>> buckets,
            boolean entryMode
    ) {
        if (buckets.isEmpty()) {
            return 0L;
        }
        long totalFlushed = 0L;
        for (Map.Entry<Long, ConcurrentHashMap<Long, AtomicLong>> tenantEntry : buckets.entrySet()) {
            Long tenantId = tenantEntry.getKey();
            ConcurrentHashMap<Long, AtomicLong> counterMap = tenantEntry.getValue();
            if (counterMap == null || counterMap.isEmpty()) {
                continue;
            }
            for (Map.Entry<Long, AtomicLong> item : counterMap.entrySet()) {
                Long bizId = item.getKey();
                AtomicLong counter = item.getValue();
                long delta = counter.getAndSet(0L);
                if (delta <= 0L) {
                    continue;
                }
                try {
                    persistDelta(tenantId, bizId, delta, entryMode);
                    totalFlushed += delta;
                    if (counter.get() == 0L) {
                        counterMap.remove(bizId, counter);
                    }
                } catch (RuntimeException ex) {
                    counter.addAndGet(delta);
                    log.warn("门户本机异步计数回库异常，已回补本机桶: tenantId={}, bizId={}, delta={}, msg={}",
                            tenantId, bizId, delta, ex.getMessage());
                }
            }
        }
        return totalFlushed;
    }

    private void persistDelta(Long tenantId, Long bizId, long delta, boolean entryMode) {
        TenantContextHolder.runWithTenant(String.valueOf(tenantId), () -> {
            if (entryMode) {
                entryMapper.incrementViewCount(bizId, tenantId, delta);
            } else {
                downloadMapper.incrementDownloadCount(bizId, tenantId, delta);
            }
        });
    }

    private static void incrementLocal(
            ConcurrentHashMap<Long, ConcurrentHashMap<Long, AtomicLong>> buckets,
            Long tenantId,
            Long bizId
    ) {
        ConcurrentHashMap<Long, AtomicLong> tenantMap = buckets.computeIfAbsent(tenantId, k -> new ConcurrentHashMap<>());
        if (tenantMap.size() >= MAX_LOCAL_KEYS_PER_TENANT && !tenantMap.containsKey(bizId)) {
            return;
        }
        tenantMap.computeIfAbsent(bizId, k -> new AtomicLong(0L)).incrementAndGet();
    }

    private StringRedisTemplate getRedis() {
        return redisTemplateProvider != null ? redisTemplateProvider.getIfAvailable() : null;
    }

    private static Long parsePositiveOrZeroLong(String raw) {
        if (raw == null || raw.isBlank()) {
            return null;
        }
        try {
            long val = Long.parseLong(raw.trim());
            return val >= 0L ? val : null;
        } catch (NumberFormatException ex) {
            return null;
        }
    }
}
