package io.github.atengk.solid.ext.auth.otp.store;

import io.github.atengk.boot.core.exception.BusinessException;
import io.github.atengk.solid.ext.auth.otp.enums.ExtAuthOtpResultCode;
import io.github.atengk.solid.ext.auth.otp.enums.OtpChannel;
import io.github.atengk.solid.ext.auth.otp.exception.OtpCooldownException;
import io.github.atengk.solid.ext.auth.otp.properties.SolidExtAuthOtpProperties;
import org.springframework.util.StringUtils;

import java.time.Clock;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Objects;

/**
 * 非生产环境无 Redis 时的有界内存三维验证码存储降级实现（行为与 {@link RedisOtpCodeStore} Lua 脚本 100% 对称）。
 *
 * @author Ateng
 * @since 2026-12-07
 */
public class InMemoryOtpCodeStore implements OtpCodeStore {

    private static final long HOUR_MILLIS = 3_600_000L;
    private static final long DAY_MILLIS = 86_400_000L;
    private static final int DEFAULT_MAX_ENTRIES = 10_000;

    private final Clock clock;
    private final Object monitor = new Object();
    private final LinkedHashMap<String, CodeEntry> codeStore = new LinkedHashMap<>(64, 0.75f, true);
    private final LinkedHashMap<String, Long> cooldownStore = new LinkedHashMap<>(64, 0.75f, true);
    private final LinkedHashMap<String, RateCounterEntry> rateStore = new LinkedHashMap<>(64, 0.75f, true);

    /**
     * 使用默认 UTC 时钟构造单机内存验证码存储。
     */
    public InMemoryOtpCodeStore() {
        this(Clock.systemUTC());
    }

    /**
     * 使用可注入时钟构造单机内存验证码存储（便于确定性测试过期、冷却与时间窗口）。
     *
     * @param clock 时间源
     */
    public InMemoryOtpCodeStore(Clock clock) {
        this.clock = Objects.requireNonNull(clock, "clock 不能为空");
    }

    @Override
    public void checkSendAllowed(
            Long tenantId,
            OtpChannel channel,
            String normalizedTarget,
            String clientIp,
            SolidExtAuthOtpProperties properties
    ) {
        synchronized (monitor) {
            long now = clock.millis();
            purgeExpiredEntries(now);
            assertCooldownAndRateLimits(tenantId, channel, normalizedTarget, clientIp, properties, now);
        }
    }

    @Override
    public void issueCode(
            Long tenantId,
            OtpChannel channel,
            String normalizedTarget,
            String clientIp,
            String code,
            SolidExtAuthOtpProperties properties
    ) {
        synchronized (monitor) {
            long now = clock.millis();
            purgeExpiredEntries(now);
            assertCooldownAndRateLimits(tenantId, channel, normalizedTarget, clientIp, properties, now);
            incrementRateAndSetCooldown(tenantId, channel, normalizedTarget, clientIp, properties, now);

            String codeKey = RedisOtpCodeStore.buildCodeKey(tenantId, channel, normalizedTarget);
            int maxEntries = resolveMaxEntries(properties);
            ensureCapacity(codeStore, maxEntries);
            long expireAt = now + properties.getExpireSeconds() * 1000L;
            codeStore.put(codeKey, new CodeEntry(code, properties.getMaxVerifyAttempts(), false, expireAt));
        }
    }

    @Override
    public void recordSilentSend(
            Long tenantId,
            OtpChannel channel,
            String normalizedTarget,
            String clientIp,
            SolidExtAuthOtpProperties properties
    ) {
        synchronized (monitor) {
            long now = clock.millis();
            purgeExpiredEntries(now);
            assertCooldownAndRateLimits(tenantId, channel, normalizedTarget, clientIp, properties, now);
            incrementRateAndSetCooldown(tenantId, channel, normalizedTarget, clientIp, properties, now);
        }
    }

    @Override
    public void rollbackIssuedCode(Long tenantId, OtpChannel channel, String normalizedTarget, String expectedCode) {
        if (!StringUtils.hasText(expectedCode)) {
            return;
        }
        synchronized (monitor) {
            String codeKey = RedisOtpCodeStore.buildCodeKey(tenantId, channel, normalizedTarget);
            CodeEntry entry = codeStore.get(codeKey);
            if (entry != null && Objects.equals(entry.code, expectedCode)) {
                codeStore.remove(codeKey);
                cooldownStore.remove(RedisOtpCodeStore.buildCooldownKey(tenantId, channel, normalizedTarget));
            }
        }
    }

    @Override
    public OtpVerifyStatus verifyAndConsume(
            Long tenantId,
            OtpChannel channel,
            String normalizedTarget,
            String submittedCode
    ) {
        synchronized (monitor) {
            long now = clock.millis();
            String codeKey = RedisOtpCodeStore.buildCodeKey(tenantId, channel, normalizedTarget);
            CodeEntry entry = codeStore.get(codeKey);
            if (entry == null || entry.expireAt <= now) {
                codeStore.remove(codeKey);
                return OtpVerifyStatus.EXPIRED_OR_MISSING;
            }
            if (entry.frozen) {
                return OtpVerifyStatus.FROZEN;
            }
            if (Objects.equals(entry.code, submittedCode != null ? submittedCode : "")) {
                codeStore.remove(codeKey);
                return OtpVerifyStatus.CONSUMED;
            }
            entry.remainingAttempts--;
            if (entry.remainingAttempts <= 0) {
                entry.frozen = true;
                return OtpVerifyStatus.FROZEN;
            }
            return OtpVerifyStatus.INVALID;
        }
    }

    private void assertCooldownAndRateLimits(
            Long tenantId,
            OtpChannel channel,
            String normalizedTarget,
            String clientIp,
            SolidExtAuthOtpProperties properties,
            long now
    ) {
        String cooldownKey = RedisOtpCodeStore.buildCooldownKey(tenantId, channel, normalizedTarget);
        Long cooldownExpireAt = cooldownStore.get(cooldownKey);
        if (cooldownExpireAt != null && cooldownExpireAt > now) {
            long retryAfter = Math.max(1L, (cooldownExpireAt - now + 999L) / 1000L);
            throw new OtpCooldownException(retryAfter);
        }
        SolidExtAuthOtpProperties.RateLimit rateLimit = properties.getRateLimit();
        assertUnderLimit(
                RedisOtpCodeStore.buildTargetRateKey("h", tenantId, channel, normalizedTarget),
                rateLimit.getTargetPerHour(),
                now
        );
        assertUnderLimit(
                RedisOtpCodeStore.buildTargetRateKey("d", tenantId, channel, normalizedTarget),
                rateLimit.getTargetPerDay(),
                now
        );
        if (StringUtils.hasText(clientIp)) {
            String safeIp = clientIp.trim();
            assertUnderLimit("solid:ext:auth-otp:rate:ip:h:" + safeIp, rateLimit.getIpPerHour(), now);
            assertUnderLimit("solid:ext:auth-otp:rate:ip:d:" + safeIp, rateLimit.getIpPerDay(), now);
        }
    }

    private void assertUnderLimit(String rateKey, int limit, long now) {
        if (limit <= 0) {
            return;
        }
        RateCounterEntry entry = rateStore.get(rateKey);
        if (entry != null && entry.expireAt > now && entry.count >= limit) {
            throw new BusinessException(ExtAuthOtpResultCode.OTP_RATE_LIMIT_EXCEEDED);
        }
    }

    private void incrementRateAndSetCooldown(
            Long tenantId,
            OtpChannel channel,
            String normalizedTarget,
            String clientIp,
            SolidExtAuthOtpProperties properties,
            long now
    ) {
        int maxEntries = resolveMaxEntries(properties);
        SolidExtAuthOtpProperties.RateLimit rateLimit = properties.getRateLimit();
        incrementRate(
                RedisOtpCodeStore.buildTargetRateKey("h", tenantId, channel, normalizedTarget),
                rateLimit.getTargetPerHour(),
                HOUR_MILLIS,
                maxEntries,
                now
        );
        incrementRate(
                RedisOtpCodeStore.buildTargetRateKey("d", tenantId, channel, normalizedTarget),
                rateLimit.getTargetPerDay(),
                DAY_MILLIS,
                maxEntries,
                now
        );
        if (StringUtils.hasText(clientIp)) {
            String safeIp = clientIp.trim();
            incrementRate("solid:ext:auth-otp:rate:ip:h:" + safeIp, rateLimit.getIpPerHour(), HOUR_MILLIS, maxEntries, now);
            incrementRate("solid:ext:auth-otp:rate:ip:d:" + safeIp, rateLimit.getIpPerDay(), DAY_MILLIS, maxEntries, now);
        }
        ensureCapacity(cooldownStore, maxEntries);
        cooldownStore.put(
                RedisOtpCodeStore.buildCooldownKey(tenantId, channel, normalizedTarget),
                now + properties.getResendCooldownSeconds() * 1000L
        );
    }

    private void incrementRate(String rateKey, int limit, long windowMillis, int maxEntries, long now) {
        if (limit <= 0) {
            return;
        }
        RateCounterEntry existing = rateStore.get(rateKey);
        if (existing != null && existing.expireAt > now) {
            existing.count++;
            return;
        }
        ensureCapacity(rateStore, maxEntries);
        rateStore.put(rateKey, new RateCounterEntry(1, now + windowMillis));
    }

    private void purgeExpiredEntries(long now) {
        codeStore.entrySet().removeIf(e -> e.getValue().expireAt <= now);
        cooldownStore.entrySet().removeIf(e -> e.getValue() <= now);
        rateStore.entrySet().removeIf(e -> e.getValue().expireAt <= now);
    }

    private static <V> void ensureCapacity(LinkedHashMap<String, V> map, int maxEntries) {
        while (map.size() >= maxEntries) {
            Iterator<Map.Entry<String, V>> iterator = map.entrySet().iterator();
            if (!iterator.hasNext()) {
                break;
            }
            iterator.next();
            iterator.remove();
        }
    }

    private static int resolveMaxEntries(SolidExtAuthOtpProperties properties) {
        return properties != null && properties.getInMemoryMaxEntries() > 0
                ? properties.getInMemoryMaxEntries()
                : DEFAULT_MAX_ENTRIES;
    }

    private static final class CodeEntry {
        private final String code;
        private int remainingAttempts;
        private boolean frozen;
        private final long expireAt;

        private CodeEntry(String code, int remainingAttempts, boolean frozen, long expireAt) {
            this.code = code;
            this.remainingAttempts = remainingAttempts;
            this.frozen = frozen;
            this.expireAt = expireAt;
        }
    }

    private static final class RateCounterEntry {
        private int count;
        private final long expireAt;

        private RateCounterEntry(int count, long expireAt) {
            this.count = count;
            this.expireAt = expireAt;
        }
    }
}
