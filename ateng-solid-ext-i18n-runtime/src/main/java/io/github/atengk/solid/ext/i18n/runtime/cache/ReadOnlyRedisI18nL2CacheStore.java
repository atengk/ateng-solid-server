package io.github.atengk.solid.ext.i18n.runtime.cache;

import io.github.atengk.boot.i18n.cache.I18nL2CacheStore;
import io.github.atengk.boot.i18n.cache.RedisI18nL2CacheStore;
import io.github.atengk.boot.i18n.properties.I18nProperties;
import org.springframework.data.redis.core.StringRedisTemplate;

import java.util.Map;
import java.util.Objects;

/**
 * 面向无数据库消费壳（如 {@code cloud-auth}）的只读 Redis L2 缓存适配器。
 *
 * <p>仅委托读取共享 Redis L2 词条桶；全部写入与驱逐操作均为空操作，
 * 从根源阻断无权威 DB Loader 的消费壳在缓存未命中时回写 {@code __ATENG_I18N_EMPTY__} 空哨兵污染集群。</p>
 *
 * @author Ateng
 * @since 2026-12-17
 */
public class ReadOnlyRedisI18nL2CacheStore implements I18nL2CacheStore {

    private final I18nL2CacheStore delegate;

    /**
     * 基于 {@link StringRedisTemplate} 与底座国际化属性构建只读 Redis L2 适配器。
     *
     * @param redisTemplate Redis 字符串模板
     * @param properties    底座国际化配置属性
     */
    public ReadOnlyRedisI18nL2CacheStore(StringRedisTemplate redisTemplate, I18nProperties properties) {
        this(new RedisI18nL2CacheStore(redisTemplate, properties));
    }

    /**
     * 基于既有 {@link I18nL2CacheStore} 委托实例构建只读适配器。
     *
     * @param delegate 底层 L2 缓存存储实例，不能为空
     */
    public ReadOnlyRedisI18nL2CacheStore(I18nL2CacheStore delegate) {
        this.delegate = Objects.requireNonNull(delegate, "delegate 不能为空");
    }

    @Override
    public L2LookupResult get(String scope, String localeTag) {
        L2LookupResult result = delegate.get(scope, localeTag);
        return result != null ? result : L2LookupResult.miss();
    }

    @Override
    public void put(String scope, String localeTag, Map<String, String> messages) {
        // 只读消费壳严禁写入或回填空哨兵，交由持有权威 DB Loader 的写端宿主负责填充 L2
    }

    @Override
    public void evict(String scope, String localeTag) {
        // 只读消费壳严禁驱逐共享集群 L2 缓存
    }

    @Override
    public void evictScope(String scope) {
        // 只读消费壳严禁驱逐共享集群 L2 缓存
    }

    @Override
    public void evictLocale(String localeTag) {
        // 只读消费壳严禁驱逐共享集群 L2 缓存
    }

    @Override
    public void evictAll() {
        // 只读消费壳严禁驱逐共享集群 L2 缓存
    }
}
