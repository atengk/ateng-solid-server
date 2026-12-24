package io.github.atengk.solid.ext.member.auth.store;

import io.github.atengk.boot.core.exception.BusinessException;
import io.github.atengk.solid.ext.member.api.enums.MemberSmsScene;
import io.github.atengk.solid.ext.member.api.enums.MemberSmsVerifyStatus;
import io.github.atengk.solid.ext.member.api.properties.SolidExtMemberProperties;
import io.github.atengk.solid.ext.member.api.result.ExtMemberResultCode;
import io.github.atengk.solid.ext.member.api.store.MemberSmsKeys;
import io.github.atengk.solid.ext.member.api.store.MemberSmsOtpStore;
import org.springframework.util.StringUtils;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * 面向无 Redis 单机开发与离线测试环境的有界内存短信验证码存储实现，
 * 与 {@link RedisMemberSmsOtpStore} 共享完全一致的键空间、冷却、分级配额、试错作废与回滚不退配额语义。
 *
 * @author Ateng
 * @since 2026-12-24
 */
public class InMemoryMemberSmsOtpStore implements MemberSmsOtpStore {

    private static final DateTimeFormatter HOUR_BUCKET_FORMATTER =
            DateTimeFormatter.ofPattern("yyyyMMddHH").withZone(ZoneOffset.UTC);
    private static final DateTimeFormatter DAY_BUCKET_FORMATTER =
            DateTimeFormatter.ofPattern("yyyyMMdd").withZone(ZoneOffset.UTC);

    private static final long HOUR_BUCKET_TTL_MILLIS = 3900_000L;
    private static final long DAY_BUCKET_TTL_MILLIS = 90000_000L;

    private final Clock clock;
    private final int maxEntries;
    private final Map<String, CodeEntry> codeEntries;
    private final Map<String, Long> cooldownEntries;
    private final Map<String, CounterEntry> counterEntries;

    public InMemoryMemberSmsOtpStore(int maxEntries) {
        this(maxEntries, Clock.systemUTC());
    }

    public InMemoryMemberSmsOtpStore(int maxEntries, Clock clock) {
        this.maxEntries = Math.max(100, maxEntries);
        this.clock = clock == null ? Clock.systemUTC() : clock;
        this.codeEntries = new BoundedLruMap<>(this.maxEntries);
        this.cooldownEntries = new BoundedLruMap<>(this.maxEntries);
        this.counterEntries = new BoundedLruMap<>(this.maxEntries);
    }

    @Override
    public synchronized void checkSendAllowed(
            Long tenantId,
            MemberSmsScene scene,
            String normalizedPhone,
            String clientIp,
            SolidExtMemberProperties properties
    ) {
        long nowMillis = clock.millis();
        pruneExpired(nowMillis);
        SolidExtMemberProperties.Sms sms = properties.getSms();
        SolidExtMemberProperties.RateLimit rateLimit = sms.getRateLimit();
        Instant now = Instant.ofEpochMilli(nowMillis);
        String hourBucket = HOUR_BUCKET_FORMATTER.format(now);
        String dayBucket = DAY_BUCKET_FORMATTER.format(now);

        if (sms.getResendCooldownSeconds() > 0) {
            String cooldownKey = MemberSmsKeys.cooldownKey(scene, tenantId, normalizedPhone);
            Long expireAt = cooldownEntries.get(cooldownKey);
            if (expireAt != null && expireAt > nowMillis) {
                throw new BusinessException(ExtMemberResultCode.SMS_RATE_LIMITED);
            }
        }
        assertWithinQuota(MemberSmsKeys.phoneHourlyRateKey(tenantId, normalizedPhone, hourBucket), rateLimit.getPhoneHourlyLimit(), nowMillis);
        assertWithinQuota(MemberSmsKeys.phoneDailyRateKey(tenantId, normalizedPhone, dayBucket), rateLimit.getPhoneDailyLimit(), nowMillis);
        if (StringUtils.hasText(clientIp)) {
            String ip = clientIp.trim();
            assertWithinQuota(MemberSmsKeys.ipHourlyRateKey(tenantId, ip, hourBucket), rateLimit.getIpHourlyLimit(), nowMillis);
            assertWithinQuota(MemberSmsKeys.ipDailyRateKey(tenantId, ip, dayBucket), rateLimit.getIpDailyLimit(), nowMillis);
        }
    }

    @Override
    public synchronized void issueCode(
            Long tenantId,
            MemberSmsScene scene,
            String normalizedPhone,
            String clientIp,
            String code,
            SolidExtMemberProperties properties
    ) {
        checkSendAllowed(tenantId, scene, normalizedPhone, clientIp, properties);

        long nowMillis = clock.millis();
        SolidExtMemberProperties.Sms sms = properties.getSms();
        Instant now = Instant.ofEpochMilli(nowMillis);
        String hourBucket = HOUR_BUCKET_FORMATTER.format(now);
        String dayBucket = DAY_BUCKET_FORMATTER.format(now);

        if (sms.getResendCooldownSeconds() > 0) {
            String cooldownKey = MemberSmsKeys.cooldownKey(scene, tenantId, normalizedPhone);
            cooldownEntries.put(cooldownKey, nowMillis + sms.getResendCooldownSeconds() * 1000L);
        }
        incrementQuota(MemberSmsKeys.phoneHourlyRateKey(tenantId, normalizedPhone, hourBucket), nowMillis, HOUR_BUCKET_TTL_MILLIS);
        incrementQuota(MemberSmsKeys.phoneDailyRateKey(tenantId, normalizedPhone, dayBucket), nowMillis, DAY_BUCKET_TTL_MILLIS);
        if (StringUtils.hasText(clientIp)) {
            String ip = clientIp.trim();
            incrementQuota(MemberSmsKeys.ipHourlyRateKey(tenantId, ip, hourBucket), nowMillis, HOUR_BUCKET_TTL_MILLIS);
            incrementQuota(MemberSmsKeys.ipDailyRateKey(tenantId, ip, dayBucket), nowMillis, DAY_BUCKET_TTL_MILLIS);
        }

        String codeKey = MemberSmsKeys.codeKey(scene, tenantId, normalizedPhone);
        long expireAtMillis = nowMillis + sms.getExpireSeconds() * 1000L;
        codeEntries.put(codeKey, new CodeEntry(code, sms.getMaxVerifyAttempts(), expireAtMillis));
    }

    @Override
    public synchronized void rollbackIssuedCode(
            Long tenantId,
            MemberSmsScene scene,
            String normalizedPhone,
            String expectedCode
    ) {
        if (!StringUtils.hasText(expectedCode)) {
            return;
        }
        String codeKey = MemberSmsKeys.codeKey(scene, tenantId, normalizedPhone);
        CodeEntry existing = codeEntries.get(codeKey);
        // 仅当当前存储仍为本次写入的验证码时删除本码与冷却，严禁退还小时/日配额
        if (existing != null && existing.code().equals(expectedCode.trim())) {
            codeEntries.remove(codeKey);
            cooldownEntries.remove(MemberSmsKeys.cooldownKey(scene, tenantId, normalizedPhone));
        }
    }

    @Override
    public synchronized MemberSmsVerifyStatus verifyAndConsume(
            Long tenantId,
            MemberSmsScene scene,
            String normalizedPhone,
            String submittedCode
    ) {
        long nowMillis = clock.millis();
        String codeKey = MemberSmsKeys.codeKey(scene, tenantId, normalizedPhone);
        CodeEntry entry = codeEntries.get(codeKey);
        if (entry == null || entry.expireAtMillis() <= nowMillis) {
            codeEntries.remove(codeKey);
            return MemberSmsVerifyStatus.EXPIRED_OR_MISSING;
        }
        if (entry.remainingAttempts() <= 0) {
            codeEntries.remove(codeKey);
            return MemberSmsVerifyStatus.FROZEN;
        }
        if (StringUtils.hasText(submittedCode) && entry.code().equals(submittedCode.trim())) {
            codeEntries.remove(codeKey);
            return MemberSmsVerifyStatus.CONSUMED;
        }
        int nextRemaining = entry.remainingAttempts() - 1;
        if (nextRemaining <= 0) {
            codeEntries.remove(codeKey);
            return MemberSmsVerifyStatus.FROZEN;
        }
        codeEntries.put(codeKey, new CodeEntry(entry.code(), nextRemaining, entry.expireAtMillis()));
        return MemberSmsVerifyStatus.INVALID;
    }

    /**
     * 获取当前有效验证码条目数量（供内存容量上限测试断言使用）。
     *
     * @return 条目数量
     */
    public synchronized int codeEntryCount() {
        return codeEntries.size();
    }

    /**
     * 获取当前配置的最大缓存条目上限。
     *
     * @return 最大条目数
     */
    public int getMaxEntries() {
        return maxEntries;
    }

    private void assertWithinQuota(String key, int limit, long nowMillis) {
        CounterEntry entry = counterEntries.get(key);
        if (entry != null && entry.expireAtMillis() > nowMillis && entry.count() >= limit) {
            throw new BusinessException(ExtMemberResultCode.SMS_RATE_LIMITED);
        }
    }

    private void incrementQuota(String key, long nowMillis, long ttlMillis) {
        CounterEntry entry = counterEntries.get(key);
        if (entry == null || entry.expireAtMillis() <= nowMillis) {
            counterEntries.put(key, new CounterEntry(1, nowMillis + ttlMillis));
        } else {
            counterEntries.put(key, new CounterEntry(entry.count() + 1, entry.expireAtMillis()));
        }
    }

    private void pruneExpired(long nowMillis) {
        pruneMap(codeEntries, nowMillis, entry -> entry.expireAtMillis() <= nowMillis);
        pruneMap(cooldownEntries, nowMillis, expireAt -> expireAt <= nowMillis);
        pruneMap(counterEntries, nowMillis, entry -> entry.expireAtMillis() <= nowMillis);
    }

    private static <V> void pruneMap(Map<String, V> map, long nowMillis, java.util.function.Predicate<V> expired) {
        Iterator<Map.Entry<String, V>> it = map.entrySet().iterator();
        while (it.hasNext()) {
            if (expired.test(it.next().getValue())) {
                it.remove();
            }
        }
    }

    private record CodeEntry(String code, int remainingAttempts, long expireAtMillis) {
    }

    private record CounterEntry(int count, long expireAtMillis) {
    }

    private static final class BoundedLruMap<K, V> extends LinkedHashMap<K, V> {

        private final int maxSize;

        private BoundedLruMap(int maxSize) {
            super(16, 0.75f, true);
            this.maxSize = maxSize;
        }

        @Override
        protected boolean removeEldestEntry(Map.Entry<K, V> eldest) {
            return size() > maxSize;
        }
    }
}
