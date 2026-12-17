package io.github.atengk.solid.ext.i18n.support;

import io.github.atengk.boot.i18n.broadcaster.I18nInvalidationBroadcaster;
import io.github.atengk.boot.i18n.cache.I18nL2CacheStore;
import io.github.atengk.boot.i18n.core.DynamicMessageSource;
import io.github.atengk.boot.i18n.web.AtengLocaleResolver;
import io.github.atengk.solid.common.constant.SolidConstants;
import io.github.atengk.solid.ext.i18n.loader.DbI18nMessageLoader;
import io.github.atengk.solid.ext.i18n.runtime.cache.ReadOnlyRedisI18nL2CacheStore;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.util.CollectionUtils;
import org.springframework.util.StringUtils;

import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/**
 * 动态多语言 L1/L2 缓存事务提交后刷新、预热填充与集群 Pub/Sub 失效广播协同组件。
 *
 * <p>仅当容器存在非只读 {@link I18nL2CacheStore} 时才执行 L2 写入或驱逐，并在预热完成后广播失效以清除只读消费壳启动竞态期的空 L1。</p>
 *
 * @author Ateng
 * @since 2026-12-17
 */
public class I18nCacheSyncSupport {

    private static final Logger log = LoggerFactory.getLogger(I18nCacheSyncSupport.class);
    private static final String PLATFORM_SCOPE = String.valueOf(SolidConstants.PLATFORM_TENANT_ID);

    private final DbI18nMessageLoader messageLoader;
    private final ObjectProvider<I18nL2CacheStore> l2CacheStoreProvider;
    private final ObjectProvider<DynamicMessageSource> dynamicMessageSourceProvider;
    private final ObjectProvider<I18nInvalidationBroadcaster> broadcasterProvider;

    /**
     * 构建缓存同步支撑组件。
     *
     * @param messageLoader                权威数据库词条加载器
     * @param l2CacheStoreProvider         可选 L2 缓存存储提供器
     * @param dynamicMessageSourceProvider 动态消息源提供器
     * @param broadcasterProvider          集群失效广播器提供器
     */
    public I18nCacheSyncSupport(
            DbI18nMessageLoader messageLoader,
            ObjectProvider<I18nL2CacheStore> l2CacheStoreProvider,
            ObjectProvider<DynamicMessageSource> dynamicMessageSourceProvider,
            ObjectProvider<I18nInvalidationBroadcaster> broadcasterProvider
    ) {
        this.messageLoader = messageLoader;
        this.l2CacheStoreProvider = l2CacheStoreProvider;
        this.dynamicMessageSourceProvider = dynamicMessageSourceProvider;
        this.broadcasterProvider = broadcasterProvider;
    }

    /**
     * 在当前事务提交后执行缓存同步动作；若无活跃事务则立即执行。
     *
     * @param action 待执行的缓存刷新或广播动作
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

    /**
     * 判断当前宿主是否具备可写的共享 L2 缓存实现（排除 {@link ReadOnlyRedisI18nL2CacheStore}）。
     *
     * @return 具备可写 L2 返回 {@code true}
     */
    public boolean isWritableL2Available() {
        return getWritableL2Store() != null;
    }

    /**
     * 刷新单个 {@code (scope, locale)} 词条桶：重装填可写 L2、清理本机 L1 并广播集群失效。
     *
     * @param scope      作用域（平台为 {@code "0"}，业务租户为租户 ID 字符串）
     * @param localeCode 归一化 BCP-47 语种标签
     */
    public void refreshBucket(String scope, String localeCode) {
        if (!StringUtils.hasText(scope) || !StringUtils.hasText(localeCode)) {
            return;
        }
        Locale locale = parseLocaleOrNull(localeCode);
        if (locale == null) {
            return;
        }
        String normalizedScope = scope.trim();
        I18nL2CacheStore l2Store = getWritableL2Store();
        if (l2Store != null) {
            Map<String, String> latest = messageLoader.loadMessages(normalizedScope, locale);
            l2Store.put(normalizedScope, localeCode, latest);
        }
        invalidateLocalAndBroadcast(normalizedScope, locale);
    }

    /**
     * 驱逐指定语种全部作用域的共享 L2 缓存与本机 L1 并广播失效（用于语种停用或物理删除后）。
     *
     * @param localeCode 归一化 BCP-47 语种标签
     */
    public void evictLocale(String localeCode) {
        if (!StringUtils.hasText(localeCode)) {
            return;
        }
        Locale locale = parseLocaleOrNull(localeCode);
        if (locale == null) {
            return;
        }
        I18nL2CacheStore l2Store = getWritableL2Store();
        if (l2Store != null) {
            l2Store.evictLocale(localeCode);
        }
        invalidateLocalAndBroadcast(null, locale);
    }

    /**
     * 批量预热平台基线与活跃租户桶写入可写 L2（若有），随后清理本机 L1 并广播一次失效。
     *
     * @param enabledLocales   目标启用语种标签列表
     * @param activeTenantIds  活跃非平台租户 ID 列表
     * @param targetLocaleCode 指定单语种时传归一化标签，全量刷新传 {@code null}
     * @return 实际预热或刷新的桶数量
     */
    public int warmupAndBroadcast(
            List<String> enabledLocales,
            List<Long> activeTenantIds,
            String targetLocaleCode
    ) {
        Set<String> scopes = new LinkedHashSet<>();
        scopes.add(PLATFORM_SCOPE);
        if (!CollectionUtils.isEmpty(activeTenantIds)) {
            for (Long tenantId : activeTenantIds) {
                if (tenantId != null && tenantId > 0L) {
                    scopes.add(String.valueOf(tenantId));
                }
            }
        }

        I18nL2CacheStore l2Store = getWritableL2Store();
        int refreshedBuckets = 0;
        if (!CollectionUtils.isEmpty(enabledLocales)) {
            for (String localeCode : enabledLocales) {
                Locale locale = parseLocaleOrNull(localeCode);
                if (locale == null) {
                    continue;
                }
                for (String scope : scopes) {
                    if (l2Store != null) {
                        Map<String, String> messages = messageLoader.loadMessages(scope, locale);
                        l2Store.put(scope, localeCode, messages);
                    }
                    refreshedBuckets++;
                }
            }
        }

        Locale broadcastLocale = StringUtils.hasText(targetLocaleCode) ? parseLocaleOrNull(targetLocaleCode) : null;
        invalidateLocalAndBroadcast(null, broadcastLocale);
        return refreshedBuckets;
    }

    private void invalidateLocalAndBroadcast(String scope, Locale locale) {
        DynamicMessageSource messageSource = dynamicMessageSourceProvider != null
                ? dynamicMessageSourceProvider.getIfAvailable()
                : null;
        if (messageSource != null) {
            messageSource.invalidateLocal(scope, locale);
        }
        I18nInvalidationBroadcaster broadcaster = broadcasterProvider != null
                ? broadcasterProvider.getIfAvailable()
                : null;
        if (broadcaster != null) {
            try {
                broadcaster.broadcast(scope, locale);
            } catch (Exception ex) {
                log.warn("多语言缓存失效广播失败（scope={}, locale={}）: {}", scope, locale, ex.getMessage());
            }
        }
    }

    private I18nL2CacheStore getWritableL2Store() {
        I18nL2CacheStore store = l2CacheStoreProvider != null ? l2CacheStoreProvider.getIfAvailable() : null;
        if (store == null || store instanceof ReadOnlyRedisI18nL2CacheStore) {
            return null;
        }
        return store;
    }

    private static Locale parseLocaleOrNull(String localeCode) {
        if (!StringUtils.hasText(localeCode)) {
            return null;
        }
        return AtengLocaleResolver.parseAndNormalize(localeCode.trim());
    }
}
