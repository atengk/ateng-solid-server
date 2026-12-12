package io.github.atengk.solid.ext.open.platform.support;

import io.github.atengk.boot.web.idempotent.store.IdempotentKeyStore;
import io.github.atengk.boot.web.idempotent.store.InMemoryIdempotentKeyStore;
import io.github.atengk.boot.web.idempotent.store.RedisIdempotentKeyStore;
import io.github.atengk.boot.web.ratelimit.store.InMemoryRateLimiterStore;
import io.github.atengk.boot.web.ratelimit.store.RateLimiterStore;
import io.github.atengk.solid.ext.open.platform.properties.SolidExtOpenPlatformProperties;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.DisposableBean;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

import java.time.Duration;
import java.util.concurrent.TimeUnit;

/**
 * 开放平台入站防重放 Nonce（Fail-Closed）与单应用动态限流协调器（零 Servlet 依赖）。
 * <p>
 * 当检测到 {@link IdempotentKeyStore} 或 {@link StringRedisTemplate} 不可用/抛出存储异常时，
 * 防重放校验严格执行 Fail-Closed 拒止策略，绝不降级放行；仅在未启用 Redis 的离线环境回退进程内存储以支持开发与测试。
 * </p>
 *
 * @author Ateng
 * @since 2026-12-12
 */
@Slf4j
public class OpenPlatformNonceRateLimitSupport implements DisposableBean {

    private static final String NONCE_KEY_PREFIX = "solid:ext:open:nonce:";
    private static final String RATE_LIMIT_KEY_PREFIX = "open:rl:";
    private static final long RATE_LIMIT_WINDOW_SECONDS = 60L;

    private final SolidExtOpenPlatformProperties properties;
    private final ObjectProvider<IdempotentKeyStore> idempotentKeyStoreProvider;
    private final ObjectProvider<RateLimiterStore> rateLimiterStoreProvider;
    private final ObjectProvider<StringRedisTemplate> stringRedisTemplateProvider;

    private final InMemoryIdempotentKeyStore fallbackNonceStore =
            new InMemoryIdempotentKeyStore(50_000, Duration.ofMinutes(15));
    private final InMemoryRateLimiterStore fallbackRateLimiterStore =
            new InMemoryRateLimiterStore(10_000, Duration.ofMinutes(5));
    private volatile RedisIdempotentKeyStore redisNonceFallbackStore;

    public OpenPlatformNonceRateLimitSupport(
            SolidExtOpenPlatformProperties properties,
            ObjectProvider<IdempotentKeyStore> idempotentKeyStoreProvider,
            ObjectProvider<RateLimiterStore> rateLimiterStoreProvider,
            ObjectProvider<StringRedisTemplate> stringRedisTemplateProvider
    ) {
        this.properties = properties;
        this.idempotentKeyStoreProvider = idempotentKeyStoreProvider;
        this.rateLimiterStoreProvider = rateLimiterStoreProvider;
        this.stringRedisTemplateProvider = stringRedisTemplateProvider;
    }

    /**
     * 尝试锁定入站 {@code X-Nonce}（Strict Fail-Closed：重放、存储异常或空键一律拒绝放行）。
     *
     * @param appKey     应用公钥标识
     * @param nonce      请求随机数
     * @param ttlSeconds 时间窗宽容秒数
     * @return 首次锁定成功返回 {@code true}，重复使用或存储故障返回 {@code false}
     */
    public boolean tryAcquireNonce(String appKey, String nonce, long ttlSeconds) {
        if (appKey == null || appKey.isBlank() || nonce == null || nonce.isBlank() || ttlSeconds <= 0L) {
            return false;
        }
        String key = NONCE_KEY_PREFIX + appKey + ":" + nonce;
        IdempotentKeyStore store = resolveNonceStore();
        try {
            return store.tryLock(key, ttlSeconds, TimeUnit.SECONDS);
        } catch (RuntimeException ex) {
            log.error(
                    "开放平台防重放 Nonce 存储异常，已按 Fail-Closed 策略拒绝请求: appKey={}, error={}",
                    appKey,
                    ex.getMessage()
            );
            return false;
        }
    }

    /**
     * 执行单应用分钟级动态限流配额扣减（每分钟按 {@code open:rl:<appKey>} 隔离计数）。
     *
     * @param appKey            应用公钥标识
     * @param appLimitPerMinute 应用级配置限流值（为空或非正时回落全局默认）
     * @return 允许放行返回 {@code true}，触发限流返回 {@code false}
     */
    public boolean tryAcquireRateLimit(String appKey, Integer appLimitPerMinute) {
        String normalizedKey = OpenPlatformContextSupport.trimToNull(appKey);
        if (normalizedKey == null) {
            return false;
        }
        long effectiveLimit = (appLimitPerMinute != null && appLimitPerMinute > 0)
                ? appLimitPerMinute
                : Math.max(1, properties.getDefaultRateLimitPerMinute());
        String key = RATE_LIMIT_KEY_PREFIX + normalizedKey;
        RateLimiterStore store = resolveRateLimiterStore();
        try {
            return store.tryAcquire(key, effectiveLimit, RATE_LIMIT_WINDOW_SECONDS, TimeUnit.SECONDS);
        } catch (RuntimeException ex) {
            log.warn("开放平台应用限流评估异常，已拒绝请求: appKey={}, error={}", normalizedKey, ex.getMessage());
            return false;
        }
    }

    /**
     * 在当前数据库事务提交后（无活跃事务时立即）重置指定应用的限流桶，使新配额即时生效。
     *
     * @param appKey 应用公钥标识
     */
    public void resetRateLimitAfterCommit(String appKey) {
        String normalizedKey = OpenPlatformContextSupport.trimToNull(appKey);
        if (normalizedKey == null) {
            return;
        }
        if (TransactionSynchronizationManager.isSynchronizationActive()) {
            TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
                @Override
                public void afterCommit() {
                    resetRateLimit(normalizedKey);
                }
            });
            return;
        }
        resetRateLimit(normalizedKey);
    }

    /**
     * 立即清除指定应用关联的限流存储桶（{@code open:rl:<appKey>}），异常仅记告警日志而不阻断主流程。
     *
     * @param appKey 应用公钥标识
     */
    public void resetRateLimit(String appKey) {
        String normalizedKey = OpenPlatformContextSupport.trimToNull(appKey);
        if (normalizedKey == null) {
            return;
        }
        String key = RATE_LIMIT_KEY_PREFIX + normalizedKey;
        RateLimiterStore store = resolveRateLimiterStore();
        try {
            store.reset(key);
        } catch (RuntimeException ex) {
            log.warn("重置开放平台应用限流桶失败: appKey={}, error={}", normalizedKey, ex.getMessage());
        }
    }

    private IdempotentKeyStore resolveNonceStore() {
        IdempotentKeyStore configured = idempotentKeyStoreProvider.getIfAvailable();
        if (configured != null) {
            return configured;
        }
        StringRedisTemplate redisTemplate = stringRedisTemplateProvider.getIfAvailable();
        if (redisTemplate != null) {
            RedisIdempotentKeyStore current = this.redisNonceFallbackStore;
            if (current == null) {
                synchronized (this) {
                    current = this.redisNonceFallbackStore;
                    if (current == null) {
                        current = new RedisIdempotentKeyStore(redisTemplate);
                        this.redisNonceFallbackStore = current;
                    }
                }
            }
            return current;
        }
        return fallbackNonceStore;
    }

    private RateLimiterStore resolveRateLimiterStore() {
        RateLimiterStore configured = rateLimiterStoreProvider.getIfAvailable();
        return configured != null ? configured : fallbackRateLimiterStore;
    }

    @Override
    public void destroy() {
        fallbackNonceStore.destroy();
        fallbackRateLimiterStore.destroy();
    }
}
