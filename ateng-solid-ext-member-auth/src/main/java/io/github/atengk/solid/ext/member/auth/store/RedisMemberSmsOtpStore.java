package io.github.atengk.solid.ext.member.auth.store;

import io.github.atengk.boot.core.exception.BusinessException;
import io.github.atengk.solid.ext.member.api.enums.MemberSmsScene;
import io.github.atengk.solid.ext.member.api.enums.MemberSmsVerifyStatus;
import io.github.atengk.solid.ext.member.api.properties.SolidExtMemberProperties;
import io.github.atengk.solid.ext.member.api.result.ExtMemberResultCode;
import io.github.atengk.solid.ext.member.api.store.MemberSmsKeys;
import io.github.atengk.solid.ext.member.api.store.MemberSmsOtpStore;
import lombok.extern.slf4j.Slf4j;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.script.DefaultRedisScript;
import org.springframework.util.StringUtils;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.util.List;
import java.util.Objects;

/**
 * 基于 Redis 单键 Lua 脚本的 C 端会员短信验证码原子存储与防刷核销实现（兼容 Redis Cluster 无 CROSSSLOT）。
 *
 * @author Ateng
 * @since 2026-12-24
 */
@Slf4j
public class RedisMemberSmsOtpStore implements MemberSmsOtpStore {

    private static final DateTimeFormatter HOUR_BUCKET_FORMATTER =
            DateTimeFormatter.ofPattern("yyyyMMddHH").withZone(ZoneOffset.UTC);
    private static final DateTimeFormatter DAY_BUCKET_FORMATTER =
            DateTimeFormatter.ofPattern("yyyyMMdd").withZone(ZoneOffset.UTC);

    private static final long HOUR_BUCKET_TTL_SECONDS = 3900L;
    private static final long DAY_BUCKET_TTL_SECONDS = 90000L;

    /**
     * 单键原子校验并核销脚本（值格式 {@code {code}:{remaining}}）：
     * 0=EXPIRED_OR_MISSING, 1=CONSUMED, 2=INVALID, 3=FROZEN。
     */
    public static final String VERIFY_CONSUME_LUA = """
            local val = redis.call('GET', KEYS[1])
            if not val then
                return 0
            end
            local sep = string.find(val, ':', 1, true)
            if not sep then
                redis.call('DEL', KEYS[1])
                return 0
            end
            local storedCode = string.sub(val, 1, sep - 1)
            local remaining = tonumber(string.sub(val, sep + 1)) or 0
            if remaining <= 0 then
                redis.call('DEL', KEYS[1])
                return 3
            end
            if storedCode == ARGV[1] then
                redis.call('DEL', KEYS[1])
                return 1
            end
            remaining = remaining - 1
            if remaining <= 0 then
                redis.call('DEL', KEYS[1])
                return 3
            end
            local pttl = redis.call('PTTL', KEYS[1])
            if pttl and pttl > 0 then
                redis.call('SET', KEYS[1], storedCode .. ':' .. tostring(remaining), 'PX', pttl)
            else
                redis.call('DEL', KEYS[1])
                return 0
            end
            return 2
            """;

    /**
     * 单键原子预占配额脚本：当前计数已达上限返回 -1，否则 INCR 并首次设置 TTL。
     */
    private static final String RESERVE_QUOTA_LUA = """
            local current = tonumber(redis.call('GET', KEYS[1]) or '0')
            local limit = tonumber(ARGV[1])
            if current >= limit then
                return -1
            end
            local nextVal = redis.call('INCR', KEYS[1])
            if nextVal == 1 then
                redis.call('EXPIRE', KEYS[1], tonumber(ARGV[2]))
            end
            return nextVal
            """;

    /**
     * 单键条件回滚验证码脚本：仅当存储值以 {@code expectedCode:} 开头时删除。
     */
    private static final String ROLLBACK_CODE_LUA = """
            local val = redis.call('GET', KEYS[1])
            if not val then
                return 0
            end
            local prefix = ARGV[1] .. ':'
            if string.sub(val, 1, #prefix) == prefix then
                redis.call('DEL', KEYS[1])
                return 1
            end
            return 0
            """;

    private static final DefaultRedisScript<Long> VERIFY_CONSUME_SCRIPT =
            buildLongScript(VERIFY_CONSUME_LUA);
    private static final DefaultRedisScript<Long> RESERVE_QUOTA_SCRIPT =
            buildLongScript(RESERVE_QUOTA_LUA);
    private static final DefaultRedisScript<Long> ROLLBACK_CODE_SCRIPT =
            buildLongScript(ROLLBACK_CODE_LUA);

    private final StringRedisTemplate stringRedisTemplate;
    private final Clock clock;

    public RedisMemberSmsOtpStore(StringRedisTemplate stringRedisTemplate) {
        this(stringRedisTemplate, Clock.systemUTC());
    }

    public RedisMemberSmsOtpStore(StringRedisTemplate stringRedisTemplate, Clock clock) {
        this.stringRedisTemplate = Objects.requireNonNull(stringRedisTemplate, "stringRedisTemplate 不能为空");
        this.clock = clock == null ? Clock.systemUTC() : clock;
    }

    @Override
    public void checkSendAllowed(
            Long tenantId,
            MemberSmsScene scene,
            String normalizedPhone,
            String clientIp,
            SolidExtMemberProperties properties
    ) {
        SolidExtMemberProperties.Sms sms = properties.getSms();
        SolidExtMemberProperties.RateLimit rateLimit = sms.getRateLimit();
        Instant now = clock.instant();
        String hourBucket = HOUR_BUCKET_FORMATTER.format(now);
        String dayBucket = DAY_BUCKET_FORMATTER.format(now);
        try {
            if (sms.getResendCooldownSeconds() > 0) {
                String cooldownKey = MemberSmsKeys.cooldownKey(scene, tenantId, normalizedPhone);
                if (Boolean.TRUE.equals(stringRedisTemplate.hasKey(cooldownKey))) {
                    throw new BusinessException(ExtMemberResultCode.SMS_RATE_LIMITED);
                }
            }
            assertWithinQuota(MemberSmsKeys.phoneHourlyRateKey(tenantId, normalizedPhone, hourBucket), rateLimit.getPhoneHourlyLimit());
            assertWithinQuota(MemberSmsKeys.phoneDailyRateKey(tenantId, normalizedPhone, dayBucket), rateLimit.getPhoneDailyLimit());
            if (StringUtils.hasText(clientIp)) {
                String ip = clientIp.trim();
                assertWithinQuota(MemberSmsKeys.ipHourlyRateKey(tenantId, ip, hourBucket), rateLimit.getIpHourlyLimit());
                assertWithinQuota(MemberSmsKeys.ipDailyRateKey(tenantId, ip, dayBucket), rateLimit.getIpDailyLimit());
            }
        } catch (BusinessException ex) {
            throw ex;
        } catch (RuntimeException ex) {
            log.error("校验短信发码频控失败（Fail-Closed）: tenantId={}, scene={}", tenantId, scene, ex);
            throw new BusinessException(ExtMemberResultCode.SMS_SEND_FAILED);
        }
    }

    @Override
    public void issueCode(
            Long tenantId,
            MemberSmsScene scene,
            String normalizedPhone,
            String clientIp,
            String code,
            SolidExtMemberProperties properties
    ) {
        SolidExtMemberProperties.Sms sms = properties.getSms();
        SolidExtMemberProperties.RateLimit rateLimit = sms.getRateLimit();
        checkSendAllowed(tenantId, scene, normalizedPhone, clientIp, properties);

        Instant now = clock.instant();
        String hourBucket = HOUR_BUCKET_FORMATTER.format(now);
        String dayBucket = DAY_BUCKET_FORMATTER.format(now);
        String cooldownKey = MemberSmsKeys.cooldownKey(scene, tenantId, normalizedPhone);
        boolean cooldownAcquired = false;
        try {
            if (sms.getResendCooldownSeconds() > 0) {
                Boolean acquired = stringRedisTemplate.opsForValue().setIfAbsent(
                        cooldownKey,
                        "1",
                        Duration.ofSeconds(sms.getResendCooldownSeconds())
                );
                if (!Boolean.TRUE.equals(acquired)) {
                    throw new BusinessException(ExtMemberResultCode.SMS_RATE_LIMITED);
                }
                cooldownAcquired = true;
            }
            reserveQuotaOrThrow(
                    MemberSmsKeys.phoneHourlyRateKey(tenantId, normalizedPhone, hourBucket),
                    rateLimit.getPhoneHourlyLimit(),
                    HOUR_BUCKET_TTL_SECONDS
            );
            reserveQuotaOrThrow(
                    MemberSmsKeys.phoneDailyRateKey(tenantId, normalizedPhone, dayBucket),
                    rateLimit.getPhoneDailyLimit(),
                    DAY_BUCKET_TTL_SECONDS
            );
            if (StringUtils.hasText(clientIp)) {
                String ip = clientIp.trim();
                reserveQuotaOrThrow(
                        MemberSmsKeys.ipHourlyRateKey(tenantId, ip, hourBucket),
                        rateLimit.getIpHourlyLimit(),
                        HOUR_BUCKET_TTL_SECONDS
                );
                reserveQuotaOrThrow(
                        MemberSmsKeys.ipDailyRateKey(tenantId, ip, dayBucket),
                        rateLimit.getIpDailyLimit(),
                        DAY_BUCKET_TTL_SECONDS
                );
            }
            String codeKey = MemberSmsKeys.codeKey(scene, tenantId, normalizedPhone);
            stringRedisTemplate.opsForValue().set(
                    codeKey,
                    code + ":" + sms.getMaxVerifyAttempts(),
                    Duration.ofSeconds(sms.getExpireSeconds())
            );
        } catch (BusinessException ex) {
            if (cooldownAcquired) {
                safeDelete(cooldownKey);
            }
            throw ex;
        } catch (RuntimeException ex) {
            if (cooldownAcquired) {
                safeDelete(cooldownKey);
            }
            log.error("写入短信验证码失败（Fail-Closed）: tenantId={}, scene={}", tenantId, scene, ex);
            throw new BusinessException(ExtMemberResultCode.SMS_SEND_FAILED);
        }
    }

    @Override
    public void rollbackIssuedCode(
            Long tenantId,
            MemberSmsScene scene,
            String normalizedPhone,
            String expectedCode
    ) {
        if (!StringUtils.hasText(expectedCode)) {
            return;
        }
        String codeKey = MemberSmsKeys.codeKey(scene, tenantId, normalizedPhone);
        String cooldownKey = MemberSmsKeys.cooldownKey(scene, tenantId, normalizedPhone);
        try {
            Long deleted = stringRedisTemplate.execute(
                    ROLLBACK_CODE_SCRIPT,
                    List.of(codeKey),
                    expectedCode.trim()
            );
            // 仅在仍持有本次刚写入的验证码时释放冷却标记，严禁退还小时/日防刷配额计数
            if (Long.valueOf(1L).equals(deleted)) {
                safeDelete(cooldownKey);
            }
        } catch (RuntimeException ex) {
            log.warn("回滚短信验证码失败: tenantId={}, scene={}", tenantId, scene, ex);
        }
    }

    @Override
    public MemberSmsVerifyStatus verifyAndConsume(
            Long tenantId,
            MemberSmsScene scene,
            String normalizedPhone,
            String submittedCode
    ) {
        if (!StringUtils.hasText(submittedCode)) {
            return MemberSmsVerifyStatus.INVALID;
        }
        String codeKey = MemberSmsKeys.codeKey(scene, tenantId, normalizedPhone);
        try {
            Long result = stringRedisTemplate.execute(
                    VERIFY_CONSUME_SCRIPT,
                    List.of(codeKey),
                    submittedCode.trim()
            );
            return mapVerifyResult(result);
        } catch (RuntimeException ex) {
            log.error("核销短信验证码异常（Fail-Closed）: tenantId={}, scene={}", tenantId, scene, ex);
            throw new BusinessException(ExtMemberResultCode.SMS_CODE_INVALID);
        }
    }

    private void assertWithinQuota(String key, int limit) {
        String raw = stringRedisTemplate.opsForValue().get(key);
        if (raw == null || raw.isBlank()) {
            return;
        }
        long current;
        try {
            current = Long.parseLong(raw.trim());
        } catch (NumberFormatException ex) {
            current = limit;
        }
        if (current >= limit) {
            throw new BusinessException(ExtMemberResultCode.SMS_RATE_LIMITED);
        }
    }

    private void reserveQuotaOrThrow(String key, int limit, long ttlSeconds) {
        Long next = stringRedisTemplate.execute(
                RESERVE_QUOTA_SCRIPT,
                List.of(key),
                String.valueOf(limit),
                String.valueOf(ttlSeconds)
        );
        if (next == null || next < 0L) {
            throw new BusinessException(ExtMemberResultCode.SMS_RATE_LIMITED);
        }
    }

    private void safeDelete(String key) {
        try {
            stringRedisTemplate.delete(key);
        } catch (RuntimeException ex) {
            log.warn("删除 Redis 键失败: key={}", key, ex);
        }
    }

    private static MemberSmsVerifyStatus mapVerifyResult(Long code) {
        if (code == null || code == 0L) {
            return MemberSmsVerifyStatus.EXPIRED_OR_MISSING;
        }
        if (code == 1L) {
            return MemberSmsVerifyStatus.CONSUMED;
        }
        if (code == 2L) {
            return MemberSmsVerifyStatus.INVALID;
        }
        return MemberSmsVerifyStatus.FROZEN;
    }

    private static DefaultRedisScript<Long> buildLongScript(String lua) {
        DefaultRedisScript<Long> script = new DefaultRedisScript<>();
        script.setScriptText(lua);
        script.setResultType(Long.class);
        return script;
    }
}
