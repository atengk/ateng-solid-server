package io.github.atengk.solid.ext.file.support;

import io.github.atengk.solid.ext.file.properties.SolidExtFileProperties;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.util.StringUtils;

import java.time.Duration;
import java.util.Iterator;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * 受控外链提取码防爆破计数与临时锁定守卫（按 {@code (shareCode, clientIp)} 维度隔离）。
 * <p>
 * 优先使用 Redis 分布式计数与锁定键；在离线测试或未装配 Redis 环境自动退回有界内存映射，确保双态语义完全一致。
 * </p>
 *
 * @author Ateng
 * @since 2026-12-30
 */
@Slf4j
@RequiredArgsConstructor
public class ExtFileShareVerifyGuard {

    private static final String FAIL_KEY_PREFIX = "solid:ext:file:share:fail:";
    private static final String LOCK_KEY_PREFIX = "solid:ext:file:share:lock:";
    private static final int MAX_LOCAL_ENTRIES = 10_000;

    private final SolidExtFileProperties properties;
    private final ObjectProvider<StringRedisTemplate> stringRedisTemplateProvider;
    private final ConcurrentHashMap<String, LocalAttemptState> localAttempts = new ConcurrentHashMap<>();

    /**
     * 检查目标 {@code (shareCode, clientIp)} 当前是否正处于提取码防爆破临时锁定期。
     *
     * @param shareCode 公开分享短码
     * @param clientIp  归一化客户端 IP
     * @return 已锁定返回 {@code true}
     */
    public boolean isLocked(String shareCode, String clientIp) {
        String keyPart = buildKeyPart(shareCode, clientIp);
        StringRedisTemplate redis = getRedisTemplate();
        if (redis != null) {
            try {
                return Boolean.TRUE.equals(redis.hasKey(LOCK_KEY_PREFIX + keyPart));
            } catch (RuntimeException ex) {
                log.warn("读取 Redis 外链防爆破锁失败，降级本地兜底检查: key={}", keyPart, ex);
            }
        }
        LocalAttemptState state = localAttempts.get(keyPart);
        if (state == null) {
            return false;
        }
        long now = System.currentTimeMillis();
        synchronized (state) {
            if (state.lockedUntilEpochMs > now) {
                return true;
            }
            if (state.windowExpireAtEpochMs <= now) {
                localAttempts.remove(keyPart, state);
            }
            return false;
        }
    }

    /**
     * 登记一次提取码校验失败；达到 {@code shareVerifyMaxFailures} 阈值时立即触发 {@code shareVerifyLockDuration} 锁定。
     *
     * @param shareCode 公开分享短码
     * @param clientIp  归一化客户端 IP
     * @return 本次失败后是否已进入锁定态
     */
    public boolean recordFailure(String shareCode, String clientIp) {
        String keyPart = buildKeyPart(shareCode, clientIp);
        int maxFailures = properties.getShareVerifyMaxFailures();
        Duration lockDuration = properties.getShareVerifyLockDuration();

        StringRedisTemplate redis = getRedisTemplate();
        if (redis != null) {
            try {
                String failKey = FAIL_KEY_PREFIX + keyPart;
                Long count = redis.opsForValue().increment(failKey);
                if (count != null && count == 1L) {
                    redis.expire(failKey, lockDuration);
                }
                if (count != null && count >= maxFailures) {
                    redis.opsForValue().set(LOCK_KEY_PREFIX + keyPart, "1", lockDuration);
                    redis.delete(failKey);
                    return true;
                }
                return false;
            } catch (RuntimeException ex) {
                log.warn("写入 Redis 外链防爆破计数失败，降级本地兜底计数: key={}", keyPart, ex);
            }
        }

        long now = System.currentTimeMillis();
        long durationMs = Math.max(1L, lockDuration.toMillis());
        evictIfOverflow(now);
        LocalAttemptState state = localAttempts.computeIfAbsent(keyPart, k -> new LocalAttemptState());
        synchronized (state) {
            if (state.lockedUntilEpochMs > now) {
                return true;
            }
            if (state.windowExpireAtEpochMs <= now) {
                state.failures = 0;
                state.windowExpireAtEpochMs = now + durationMs;
            }
            state.failures++;
            if (state.failures >= maxFailures) {
                state.failures = 0;
                state.lockedUntilEpochMs = now + durationMs;
                state.windowExpireAtEpochMs = state.lockedUntilEpochMs;
                return true;
            }
            return false;
        }
    }

    /**
     * 提取码校验通过后清除该 {@code (shareCode, clientIp)} 的历史失败计数。
     *
     * @param shareCode 公开分享短码
     * @param clientIp  归一化客户端 IP
     */
    public void clearFailures(String shareCode, String clientIp) {
        String keyPart = buildKeyPart(shareCode, clientIp);
        StringRedisTemplate redis = getRedisTemplate();
        if (redis != null) {
            try {
                redis.delete(FAIL_KEY_PREFIX + keyPart);
            } catch (RuntimeException ex) {
                log.warn("清理 Redis 外链失败计数异常（已忽略）: key={}", keyPart, ex);
            }
        }
        localAttempts.remove(keyPart);
    }

    private StringRedisTemplate getRedisTemplate() {
        return stringRedisTemplateProvider != null ? stringRedisTemplateProvider.getIfAvailable() : null;
    }

    private void evictIfOverflow(long now) {
        if (localAttempts.size() < MAX_LOCAL_ENTRIES) {
            return;
        }
        Iterator<Map.Entry<String, LocalAttemptState>> it = localAttempts.entrySet().iterator();
        while (it.hasNext()) {
            Map.Entry<String, LocalAttemptState> entry = it.next();
            LocalAttemptState s = entry.getValue();
            if (s.lockedUntilEpochMs <= now && s.windowExpireAtEpochMs <= now) {
                it.remove();
            }
        }
    }

    private static String buildKeyPart(String shareCode, String clientIp) {
        String code = StringUtils.hasText(shareCode) ? shareCode.trim() : "unknown";
        String ip = StringUtils.hasText(clientIp) ? clientIp.trim() : "unknown";
        return code + ":" + ip;
    }

    private static final class LocalAttemptState {
        private int failures;
        private long windowExpireAtEpochMs;
        private long lockedUntilEpochMs;
    }
}
