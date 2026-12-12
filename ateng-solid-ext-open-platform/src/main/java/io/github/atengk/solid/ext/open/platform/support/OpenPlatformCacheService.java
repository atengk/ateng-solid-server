package io.github.atengk.solid.ext.open.platform.support;

import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import io.github.atengk.boot.core.context.TenantContextHolder;
import io.github.atengk.boot.core.util.JsonUtil;
import io.github.atengk.solid.ext.open.platform.entity.ExtOpenApp;
import io.github.atengk.solid.ext.open.platform.entity.ExtOpenWebhook;
import io.github.atengk.solid.ext.open.platform.mapper.ExtOpenAppMapper;
import io.github.atengk.solid.ext.open.platform.mapper.ExtOpenWebhookMapper;
import io.github.atengk.solid.ext.open.platform.properties.SolidExtOpenPlatformProperties;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.util.CollectionUtils;
import org.springframework.util.StringUtils;

import java.util.Collections;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

/**
 * 开放平台热点应用凭据与租户出站 Webhook 订阅 60 秒有界本地缓存及 Redis Pub/Sub 跨节点热驱逐协调服务（零 Servlet 依赖）。
 * <p>
 * 对未知 {@code AppKey} 绝不写入本地缓存，防止公网高频恶意扫描导致堆内存膨胀；
 * 任一节点变更应用、Webhook 状态/熔断状态或轮换/吊销密钥后，在事务提交后立即驱逐本节点缓存并向集群广播驱逐信号。
 * </p>
 *
 * @author Ateng
 * @since 2026-12-12
 */
@Slf4j
public class OpenPlatformCacheService {

    /**
     * Redis Pub/Sub 集群缓存热驱逐频道名称
     */
    public static final String CACHE_EVICT_CHANNEL = "solid:ext:open-platform:cache-evict";

    /**
     * 缓存驱逐消息类型：入站应用
     */
    public static final String EVICT_KIND_APP = "APP";

    /**
     * 缓存驱逐消息类型：出站 Webhook 订阅
     */
    public static final String EVICT_KIND_WEBHOOK = "WEBHOOK";

    private static final int MAX_LOCAL_ENTRIES = 10_000;

    private final ExtOpenAppMapper extOpenAppMapper;
    private final ExtOpenWebhookMapper extOpenWebhookMapper;
    private final SolidExtOpenPlatformProperties properties;
    private final ObjectProvider<StringRedisTemplate> redisTemplateProvider;
    private final String nodeId = UUID.randomUUID().toString();
    private final ConcurrentHashMap<String, CacheEntry<ExtOpenApp>> appCache = new ConcurrentHashMap<>();
    private final ConcurrentHashMap<Long, CacheEntry<List<ExtOpenWebhook>>> tenantWebhookCache = new ConcurrentHashMap<>();

    public OpenPlatformCacheService(
            ExtOpenAppMapper extOpenAppMapper,
            SolidExtOpenPlatformProperties properties,
            ObjectProvider<StringRedisTemplate> redisTemplateProvider
    ) {
        this(extOpenAppMapper, null, properties, redisTemplateProvider);
    }

    public OpenPlatformCacheService(
            ExtOpenAppMapper extOpenAppMapper,
            ExtOpenWebhookMapper extOpenWebhookMapper,
            SolidExtOpenPlatformProperties properties,
            ObjectProvider<StringRedisTemplate> redisTemplateProvider
    ) {
        this.extOpenAppMapper = extOpenAppMapper;
        this.extOpenWebhookMapper = extOpenWebhookMapper;
        this.properties = properties;
        this.redisTemplateProvider = redisTemplateProvider;
    }

    /**
     * 按 {@code appKey} 查找未逻辑删除的开放应用实体（优先命中本地有界短 TTL 缓存，未命中则忽略租户回源查询）。
     *
     * @param appKey 应用公钥标识
     * @return 命中的应用实体；不存在或已删除时返回 {@code null}
     */
    public ExtOpenApp getAppByKey(String appKey) {
        String normalizedKey = OpenPlatformContextSupport.trimToNull(appKey);
        if (normalizedKey == null) {
            return null;
        }
        long ttlMillis = Math.max(0L, properties.getCacheTtlSeconds()) * 1000L;
        if (ttlMillis > 0L) {
            CacheEntry<ExtOpenApp> cached = appCache.get(normalizedKey);
            if (cached != null) {
                if (cached.expireAtMillis() > System.currentTimeMillis()) {
                    return cached.value();
                }
                appCache.remove(normalizedKey, cached);
            }
        }

        ExtOpenApp loaded = TenantContextHolder.runWithoutTenant(() -> extOpenAppMapper.selectOne(
                Wrappers.<ExtOpenApp>lambdaQuery()
                        .eq(ExtOpenApp::getAppKey, normalizedKey)
                        .last("LIMIT 1")
        ));
        if (loaded != null && ttlMillis > 0L) {
            putCacheBounded(appCache, normalizedKey, loaded, System.currentTimeMillis() + ttlMillis);
        }
        return loaded;
    }

    /**
     * 查询指定租户下全部未逻辑删除的出站 Webhook 订阅配置（优先命中本地有界短 TTL 缓存）。
     *
     * @param tenantId 目标租户主键
     * @return 订阅列表（永不为 {@code null}）
     */
    public List<ExtOpenWebhook> listTenantWebhooks(Long tenantId) {
        if (tenantId == null || extOpenWebhookMapper == null) {
            return Collections.emptyList();
        }
        long ttlMillis = Math.max(0L, properties.getCacheTtlSeconds()) * 1000L;
        if (ttlMillis > 0L) {
            CacheEntry<List<ExtOpenWebhook>> cached = tenantWebhookCache.get(tenantId);
            if (cached != null) {
                if (cached.expireAtMillis() > System.currentTimeMillis()) {
                    return cached.value();
                }
                tenantWebhookCache.remove(tenantId, cached);
            }
        }

        List<ExtOpenWebhook> loaded = TenantContextHolder.runWithTenant(tenantId, () -> extOpenWebhookMapper.selectList(
                Wrappers.<ExtOpenWebhook>lambdaQuery()
                        .eq(ExtOpenWebhook::getTenantId, tenantId)
                        .orderByAsc(ExtOpenWebhook::getId)
        ));
        List<ExtOpenWebhook> immutable = CollectionUtils.isEmpty(loaded)
                ? Collections.emptyList()
                : List.copyOf(loaded);
        if (ttlMillis > 0L) {
            putCacheBounded(tenantWebhookCache, tenantId, immutable, System.currentTimeMillis() + ttlMillis);
        }
        return immutable;
    }

    /**
     * 在当前数据库事务提交后（无活跃事务时立即）驱逐指定 {@code appKey} 的本地缓存并广播集群 Pub/Sub 失效消息。
     *
     * @param appKey 目标应用公钥标识
     */
    public void evictAppAfterCommit(String appKey) {
        String normalizedKey = OpenPlatformContextSupport.trimToNull(appKey);
        if (normalizedKey == null) {
            return;
        }
        if (TransactionSynchronizationManager.isSynchronizationActive()) {
            TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
                @Override
                public void afterCommit() {
                    evictLocalAndBroadcast(EVICT_KIND_APP, normalizedKey);
                }
            });
            return;
        }
        evictLocalAndBroadcast(EVICT_KIND_APP, normalizedKey);
    }

    /**
     * 在当前数据库事务提交后（无活跃事务时立即）驱逐指定租户的出站 Webhook 缓存并广播集群 Pub/Sub 失效消息。
     *
     * @param tenantId 目标租户主键
     */
    public void evictWebhooksByTenantAfterCommit(Long tenantId) {
        if (tenantId == null) {
            return;
        }
        String key = String.valueOf(tenantId);
        if (TransactionSynchronizationManager.isSynchronizationActive()) {
            TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
                @Override
                public void afterCommit() {
                    evictLocalAndBroadcast(EVICT_KIND_WEBHOOK, key);
                }
            });
            return;
        }
        evictLocalAndBroadcast(EVICT_KIND_WEBHOOK, key);
    }

    /**
     * 立即清除本节点指定类型与键的缓存并发送集群驱逐通知。
     *
     * @param kind 驱逐对象分类
     * @param key  缓存键
     */
    public void evictLocalAndBroadcast(String kind, String key) {
        evictLocalOnly(kind, key);
        StringRedisTemplate redisTemplate = redisTemplateProvider.getIfAvailable();
        if (redisTemplate == null) {
            return;
        }
        try {
            CacheEvictMessage payload = new CacheEvictMessage(nodeId, kind, key);
            redisTemplate.convertAndSend(CACHE_EVICT_CHANNEL, JsonUtil.toJsonString(payload));
        } catch (Exception ex) {
            log.warn("广播开放平台缓存驱逐消息失败: kind={}, key={}, error={}", kind, key, ex.getMessage());
        }
    }

    /**
     * 处理来自 Redis Pub/Sub 频道的集群缓存驱逐消息（忽略本节点自身回环通知）。
     *
     * @param rawJson Pub/Sub JSON 消息正文
     */
    public void handleEvictMessage(String rawJson) {
        if (!StringUtils.hasText(rawJson)) {
            return;
        }
        try {
            CacheEvictMessage msg = JsonUtil.parseObject(rawJson, CacheEvictMessage.class);
            if (msg == null || nodeId.equals(msg.nodeId())) {
                return;
            }
            evictLocalOnly(msg.kind(), msg.key());
        } catch (Exception ex) {
            log.warn("解析开放平台缓存驱逐消息失败: payload={}, error={}", rawJson, ex.getMessage());
        }
    }

    /**
     * 返回当前节点标识（仅供单测观测防回环行为）。
     *
     * @return 当前节点唯一标识
     */
    String getNodeId() {
        return nodeId;
    }

    private void evictLocalOnly(String kind, String key) {
        if (EVICT_KIND_APP.equals(kind)) {
            if (StringUtils.hasText(key)) {
                appCache.remove(key.trim());
            } else {
                appCache.clear();
            }
            return;
        }
        if (EVICT_KIND_WEBHOOK.equals(kind)) {
            if (!StringUtils.hasText(key)) {
                tenantWebhookCache.clear();
                return;
            }
            try {
                tenantWebhookCache.remove(Long.parseLong(key.trim()));
            } catch (NumberFormatException ex) {
                tenantWebhookCache.clear();
            }
        }
    }

    private static <K, V> void putCacheBounded(
            ConcurrentHashMap<K, CacheEntry<V>> cache,
            K key,
            V value,
            long expireAtMillis
    ) {
        if (cache.size() >= MAX_LOCAL_ENTRIES) {
            long now = System.currentTimeMillis();
            Iterator<Map.Entry<K, CacheEntry<V>>> iterator = cache.entrySet().iterator();
            while (iterator.hasNext()) {
                Map.Entry<K, CacheEntry<V>> entry = iterator.next();
                if (entry.getValue().expireAtMillis() <= now) {
                    iterator.remove();
                }
            }
            if (cache.size() >= MAX_LOCAL_ENTRIES) {
                cache.clear();
            }
        }
        cache.put(key, new CacheEntry<>(value, expireAtMillis));
    }

    private record CacheEntry<T>(T value, long expireAtMillis) {
    }

    /**
     * 跨节点 Redis Pub/Sub 缓存驱逐消息载荷。
     *
     * @param nodeId 发送节点唯一标识
     * @param kind   目标类型（APP / WEBHOOK）
     * @param key    缓存键
     */
    public record CacheEvictMessage(String nodeId, String kind, String key) {
    }
}
