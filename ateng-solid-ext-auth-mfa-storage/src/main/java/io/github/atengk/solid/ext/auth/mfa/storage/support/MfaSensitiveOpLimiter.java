package io.github.atengk.solid.ext.auth.mfa.storage.support;

import io.github.atengk.boot.core.code.CommonResultCode;
import io.github.atengk.boot.core.exception.BusinessException;
import io.github.atengk.solid.ext.auth.mfa.api.properties.SolidExtAuthMfaProperties;
import io.github.atengk.solid.ext.auth.mfa.api.result.ExtAuthMfaResultCode;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.script.DefaultRedisScript;

import java.util.Collections;
import java.util.Iterator;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * 个人中心高敏操作（解绑 MFA / 重新生成恢复码）独立滑窗防爆破频控器。
 * <p>
 * 仅按 {@code tenantId:userId} 维度计数，单窗默认最多允许 5 次核验失败、锁定 15 分钟；
 * 在生产分布式 Redis 出现故障时采取 Fail-Closed 策略拒绝敏感校验。
 * </p>
 *
 * @author Ateng
 * @since 2026-12-11
 */
public class MfaSensitiveOpLimiter {

    private static final String KEY_PREFIX = "solid:ext:auth-mfa:sensitive-op:";
    private static final int MAX_LOCAL_ENTRIES = 10_000;
    private static final DefaultRedisScript<Long> INCREMENT_SCRIPT = new DefaultRedisScript<>(
            "local c = redis.call('INCR', KEYS[1]); if tonumber(c) == 1 then redis.call('PEXPIRE', KEYS[1], tonumber(ARGV[1])); end; return c;",
            Long.class
    );

    private final ObjectProvider<StringRedisTemplate> redisTemplateProvider;
    private final SolidExtAuthMfaProperties mfaProperties;
    private final ConcurrentHashMap<String, LocalWindow> localWindows = new ConcurrentHashMap<>();

    /**
     * 构造高敏操作防爆破频控器。
     *
     * @param redisTemplateProvider Redis 字符串模板可选提供者
     * @param mfaProperties         MFA 扩展配置属性
     */
    public MfaSensitiveOpLimiter(
            ObjectProvider<StringRedisTemplate> redisTemplateProvider,
            SolidExtAuthMfaProperties mfaProperties
    ) {
        this.redisTemplateProvider = redisTemplateProvider;
        this.mfaProperties = mfaProperties;
    }

    /**
     * 前置检查目标用户在当前个人中心高敏操作维度是否已处于锁定态。
     *
     * @param tenantId 归属租户主键
     * @param userId   用户主键
     */
    public void assertNotLocked(Long tenantId, Long userId) {
        String key = buildKey(tenantId, userId);
        int maxAttempts = resolveMaxAttempts();
        StringRedisTemplate redis = resolveRedisTemplate();
        if (redis != null) {
            try {
                String raw = redis.opsForValue().get(key);
                if (raw != null && !raw.isBlank() && Long.parseLong(raw.trim()) >= maxAttempts) {
                    throw new BusinessException(ExtAuthMfaResultCode.MFA_SENSITIVE_OP_LOCKED);
                }
                return;
            } catch (BusinessException ex) {
                throw ex;
            } catch (Exception ex) {
                throw new BusinessException(CommonResultCode.INTERNAL_SERVER_ERROR,
                        "MFA 安全频控校验不可用，请稍后重试", ex);
            }
        }

        long now = System.currentTimeMillis();
        LocalWindow window = localWindows.get(key);
        if (window != null) {
            if (window.expireAtMillis <= now) {
                localWindows.remove(key, window);
                return;
            }
            if (window.count.get() >= maxAttempts) {
                throw new BusinessException(ExtAuthMfaResultCode.MFA_SENSITIVE_OP_LOCKED);
            }
        }
    }

    /**
     * 记录一次二次安全校验失败，若累计失败次数达到阈值立即抛出 {@code 115014} 锁定异常。
     *
     * @param tenantId 归属租户主键
     * @param userId   用户主键
     */
    public void recordFailureAndThrowIfLocked(Long tenantId, Long userId) {
        String key = buildKey(tenantId, userId);
        int maxAttempts = resolveMaxAttempts();
        long lockMillis = resolveLockSeconds() * 1000L;
        StringRedisTemplate redis = resolveRedisTemplate();
        if (redis != null) {
            try {
                Long current = redis.execute(
                        INCREMENT_SCRIPT,
                        Collections.singletonList(key),
                        String.valueOf(lockMillis)
                );
                if (current != null && current >= maxAttempts) {
                    throw new BusinessException(ExtAuthMfaResultCode.MFA_SENSITIVE_OP_LOCKED);
                }
                return;
            } catch (BusinessException ex) {
                throw ex;
            } catch (Exception ex) {
                throw new BusinessException(CommonResultCode.INTERNAL_SERVER_ERROR,
                        "MFA 安全频控记录异常，请稍后重试", ex);
            }
        }

        long now = System.currentTimeMillis();
        evictExpiredLocalWindows(now);
        LocalWindow updated = localWindows.compute(key, (k, existing) -> {
            if (existing == null || existing.expireAtMillis <= now) {
                LocalWindow fresh = new LocalWindow(now + lockMillis);
                fresh.count.set(1);
                return fresh;
            }
            existing.count.incrementAndGet();
            return existing;
        });
        if (updated.count.get() >= maxAttempts) {
            throw new BusinessException(ExtAuthMfaResultCode.MFA_SENSITIVE_OP_LOCKED);
        }
    }

    /**
     * 在二次核验通过后清零该用户的失败频控计数。
     *
     * @param tenantId 归属租户主键
     * @param userId   用户主键
     */
    public void clearFailures(Long tenantId, Long userId) {
        String key = buildKey(tenantId, userId);
        localWindows.remove(key);
        StringRedisTemplate redis = resolveRedisTemplate();
        if (redis != null) {
            try {
                redis.delete(key);
            } catch (Exception ignored) {
                // 主流程已通过校验，删除清理异常允许依赖自然过期兜底
            }
        }
    }

    private StringRedisTemplate resolveRedisTemplate() {
        return redisTemplateProvider != null ? redisTemplateProvider.getIfAvailable() : null;
    }

    private int resolveMaxAttempts() {
        return mfaProperties != null && mfaProperties.getSensitiveOpMaxAttempts() > 0
                ? mfaProperties.getSensitiveOpMaxAttempts()
                : 5;
    }

    private long resolveLockSeconds() {
        return mfaProperties != null && mfaProperties.getSensitiveOpLockSeconds() > 0
                ? mfaProperties.getSensitiveOpLockSeconds()
                : 900L;
    }

    private static String buildKey(Long tenantId, Long userId) {
        long safeTenant = tenantId != null ? tenantId : 0L;
        long safeUser = userId != null ? userId : 0L;
        return KEY_PREFIX + safeTenant + ":" + safeUser;
    }

    private void evictExpiredLocalWindows(long now) {
        if (localWindows.size() < MAX_LOCAL_ENTRIES) {
            return;
        }
        Iterator<Map.Entry<String, LocalWindow>> it = localWindows.entrySet().iterator();
        while (it.hasNext()) {
            Map.Entry<String, LocalWindow> entry = it.next();
            if (entry.getValue().expireAtMillis <= now) {
                it.remove();
            }
        }
    }

    private static final class LocalWindow {
        private final long expireAtMillis;
        private final AtomicInteger count = new AtomicInteger(0);

        private LocalWindow(long expireAtMillis) {
            this.expireAtMillis = expireAtMillis;
        }
    }
}
