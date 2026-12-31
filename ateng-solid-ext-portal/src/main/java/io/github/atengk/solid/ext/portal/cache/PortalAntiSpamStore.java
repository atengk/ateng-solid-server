package io.github.atengk.solid.ext.portal.cache;

import io.github.atengk.solid.ext.portal.properties.SolidExtPortalProperties;
import io.github.atengk.solid.ext.portal.support.PortalLeadCryptoHelper;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.util.StringUtils;

import java.time.Duration;
import java.util.Iterator;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * 门户公开下载 60 秒同 IP 计数去重窗与留资同联系方式小时级防轰炸频控存储（Redis 优先 + 无 Redis 有界内存自适应退化，零 Servlet 依赖）。
 *
 * @author Ateng
 * @since 2026-12-31
 */
@Slf4j
public class PortalAntiSpamStore {

    private static final String DOWNLOAD_DEDUP_PREFIX = "portal:dl:dedup:";
    private static final String LEAD_CONTACT_RATE_PREFIX = "portal:lead:contact:";
    private static final Duration CONTACT_RATE_WINDOW = Duration.ofHours(1);
    private static final int MAX_LOCAL_ENTRIES = 16_384;

    private final SolidExtPortalProperties properties;
    private final ObjectProvider<StringRedisTemplate> redisTemplateProvider;
    private final ConcurrentHashMap<String, Long> localDownloadDedup = new ConcurrentHashMap<>();
    private final ConcurrentHashMap<String, LocalWindowCounter> localContactCounters = new ConcurrentHashMap<>();

    public PortalAntiSpamStore(
            SolidExtPortalProperties properties,
            ObjectProvider<StringRedisTemplate> redisTemplateProvider
    ) {
        this.properties = properties;
        this.redisTemplateProvider = redisTemplateProvider;
    }

    /**
     * 尝试登记单 IP 在 60 秒去重窗口内的首次资料下载；返回 {@code true} 表示允许计入下载次数，{@code false} 表示窗口内重复点击跳过计数。
     *
     * @param tenantId   目标站点租户主键
     * @param downloadId 公开资料主键
     * @param clientIp   客户端来源 IP
     * @return 首次命中窗口返回 {@code true}
     */
    public boolean tryMarkDownloadCountWindow(Long tenantId, Long downloadId, String clientIp) {
        if (tenantId == null || downloadId == null) {
            return false;
        }
        String safeIp = StringUtils.hasText(clientIp) ? clientIp.trim() : "unknown";
        String ipHash = PortalLeadCryptoHelper.sha256Hex(safeIp).substring(0, 16);
        String key = DOWNLOAD_DEDUP_PREFIX + tenantId + ":" + downloadId + ":" + ipHash;
        Duration ttl = resolveDownloadDedupTtl();

        StringRedisTemplate redis = getRedis();
        if (redis != null) {
            try {
                Boolean marked = redis.opsForValue().setIfAbsent(key, "1", ttl);
                return Boolean.TRUE.equals(marked);
            } catch (RuntimeException ex) {
                log.warn("写入门户下载去重窗 Redis 失败，降级使用本机去重窗: msg={}", ex.getMessage());
            }
        }

        long now = System.currentTimeMillis();
        long expireAt = now + ttl.toMillis();
        if (localDownloadDedup.size() >= MAX_LOCAL_ENTRIES) {
            pruneExpiredDedup(now);
        }
        final boolean[] acquired = {false};
        localDownloadDedup.compute(key, (k, existingExpire) -> {
            if (existingExpire == null || existingExpire <= now) {
                acquired[0] = true;
                return expireAt;
            }
            return existingExpire;
        });
        return acquired[0];
    }

    /**
     * 核验并累加指定联系方式摘要在 1 小时窗口内的留资提交次数；未超限返回 {@code true}，超限返回 {@code false}。
     *
     * @param tenantId    目标站点租户主键
     * @param contactHash 联系方式 SHA-256 摘要
     * @param hourlyLimit 每小时允许上限
     * @return 允许继续提交返回 {@code true}，超限返回 {@code false}
     */
    public boolean tryConsumeContactHourlyQuota(Long tenantId, String contactHash, int hourlyLimit) {
        if (hourlyLimit <= 0 || !StringUtils.hasText(contactHash)) {
            return true;
        }
        String key = LEAD_CONTACT_RATE_PREFIX + tenantId + ":" + contactHash;
        StringRedisTemplate redis = getRedis();
        if (redis != null) {
            try {
                Long count = redis.opsForValue().increment(key);
                if (count != null && count == 1L) {
                    redis.expire(key, CONTACT_RATE_WINDOW);
                }
                return count == null || count <= hourlyLimit;
            } catch (RuntimeException ex) {
                log.warn("留资联系方式防轰炸计数访问 Redis 失败，降级使用本机窗口: msg={}", ex.getMessage());
            }
        }

        long now = System.currentTimeMillis();
        long windowMillis = CONTACT_RATE_WINDOW.toMillis();
        if (localContactCounters.size() >= MAX_LOCAL_ENTRIES) {
            pruneExpiredCounters(now);
        }
        final boolean[] allowed = {false};
        localContactCounters.compute(key, (k, existing) -> {
            if (existing == null || existing.expireAtMillis() <= now) {
                allowed[0] = 1 <= hourlyLimit;
                return new LocalWindowCounter(1, now + windowMillis);
            }
            int nextCount = existing.count() + 1;
            allowed[0] = nextCount <= hourlyLimit;
            return new LocalWindowCounter(nextCount, existing.expireAtMillis());
        });
        return allowed[0];
    }

    private Duration resolveDownloadDedupTtl() {
        Duration configured = properties != null && properties.getMedia() != null
                ? properties.getMedia().getDownloadCountDedupTtl()
                : null;
        if (configured == null || configured.isZero() || configured.isNegative()) {
            return Duration.ofSeconds(60);
        }
        return configured;
    }

    private void pruneExpiredDedup(long now) {
        Iterator<Map.Entry<String, Long>> it = localDownloadDedup.entrySet().iterator();
        int removed = 0;
        while (it.hasNext()) {
            if (it.next().getValue() <= now) {
                it.remove();
                removed++;
            }
        }
        if (localDownloadDedup.size() >= MAX_LOCAL_ENTRIES && removed == 0) {
            localDownloadDedup.clear();
        }
    }

    private void pruneExpiredCounters(long now) {
        Iterator<Map.Entry<String, LocalWindowCounter>> it = localContactCounters.entrySet().iterator();
        int removed = 0;
        while (it.hasNext()) {
            if (it.next().getValue().expireAtMillis() <= now) {
                it.remove();
                removed++;
            }
        }
        if (localContactCounters.size() >= MAX_LOCAL_ENTRIES && removed == 0) {
            localContactCounters.clear();
        }
    }

    private StringRedisTemplate getRedis() {
        return redisTemplateProvider != null ? redisTemplateProvider.getIfAvailable() : null;
    }

    private record LocalWindowCounter(int count, long expireAtMillis) {
    }
}
