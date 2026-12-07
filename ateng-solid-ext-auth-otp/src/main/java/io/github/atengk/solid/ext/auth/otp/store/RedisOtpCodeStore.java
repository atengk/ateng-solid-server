package io.github.atengk.solid.ext.auth.otp.store;

import io.github.atengk.boot.core.exception.BusinessException;
import io.github.atengk.solid.ext.auth.otp.enums.ExtAuthOtpResultCode;
import io.github.atengk.solid.ext.auth.otp.enums.OtpChannel;
import io.github.atengk.solid.ext.auth.otp.exception.OtpCooldownException;
import io.github.atengk.solid.ext.auth.otp.properties.SolidExtAuthOtpProperties;
import org.springframework.dao.DataAccessException;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.script.DefaultRedisScript;
import org.springframework.util.StringUtils;

import java.util.List;

/**
 * 基于 {@link StringRedisTemplate} 与单条 Lua 脚本的分布式三维验证码存储实现。
 * <p>
 * 严格遵循 Fail-Closed 原则：Redis 执行发生任何 {@link DataAccessException} 或异常空结果时
 * 直接抛出 {@code 112009 OTP_STORE_UNAVAILABLE}，绝不静默跳过检查或切换本地内存。
 * </p>
 *
 * @author Ateng
 * @since 2026-12-07
 */
public class RedisOtpCodeStore implements OtpCodeStore {

    private static final String KEY_PREFIX = "solid:ext:auth-otp:";
    private static final String COOLDOWN_PREFIX = "COOLDOWN:";
    private static final String RESULT_OK = "OK";
    private static final String RESULT_RATE_LIMIT = "RATE_LIMIT";
    private static final String RESULT_MISSING = "MISSING";
    private static final String RESULT_FROZEN = "FROZEN";
    private static final String RESULT_CONSUMED = "CONSUMED";
    private static final String RESULT_INVALID = "INVALID";

    private static final DefaultRedisScript<String> CHECK_SEND_ALLOWED_SCRIPT = createScript("""
            if redis.call('EXISTS', KEYS[1]) == 1 then
              local pttl = redis.call('PTTL', KEYS[1])
              if pttl and pttl > 0 then
                return 'COOLDOWN:' .. tostring(math.ceil(pttl / 1000))
              end
              return 'COOLDOWN:' .. ARGV[5]
            end
            for i = 1, 4 do
              local limit = tonumber(ARGV[i])
              if limit and limit > 0 then
                local cur = tonumber(redis.call('GET', KEYS[i + 1]) or '0')
                if cur >= limit then
                  return 'RATE_LIMIT'
                end
              end
            end
            return 'OK'
            """);

    private static final DefaultRedisScript<String> ISSUE_OR_SILENT_SCRIPT = createScript("""
            if redis.call('EXISTS', KEYS[1]) == 1 then
              local pttl = redis.call('PTTL', KEYS[1])
              if pttl and pttl > 0 then
                return 'COOLDOWN:' .. tostring(math.ceil(pttl / 1000))
              end
              return 'COOLDOWN:' .. ARGV[5]
            end
            for i = 1, 4 do
              local limit = tonumber(ARGV[i])
              if limit and limit > 0 then
                local cur = tonumber(redis.call('GET', KEYS[i + 1]) or '0')
                if cur >= limit then
                  return 'RATE_LIMIT'
                end
              end
            end
            local ttls = { 3600, 86400, 3600, 86400 }
            for i = 1, 4 do
              local limit = tonumber(ARGV[i])
              if limit and limit > 0 then
                local newVal = redis.call('INCR', KEYS[i + 1])
                if newVal == 1 then
                  redis.call('EXPIRE', KEYS[i + 1], ttls[i])
                end
              end
            end
            redis.call('SET', KEYS[1], '1', 'EX', tonumber(ARGV[5]))
            if ARGV[6] == '1' then
              redis.call('DEL', KEYS[6])
              redis.call('HSET', KEYS[6], 'code', ARGV[7], 'remainingAttempts', ARGV[8], 'frozen', '0')
              redis.call('EXPIRE', KEYS[6], tonumber(ARGV[9]))
            end
            return 'OK'
            """);

    private static final DefaultRedisScript<String> ROLLBACK_SCRIPT = createScript("""
            if redis.call('EXISTS', KEYS[1]) == 0 then
              return 'SKIPPED'
            end
            local currentCode = redis.call('HGET', KEYS[1], 'code')
            if currentCode == ARGV[1] then
              redis.call('DEL', KEYS[1], KEYS[2])
              return 'ROLLED_BACK'
            end
            return 'SKIPPED'
            """);

    private static final DefaultRedisScript<String> VERIFY_CONSUME_SCRIPT = createScript("""
            if redis.call('EXISTS', KEYS[1]) == 0 then
              return 'MISSING'
            end
            if redis.call('HGET', KEYS[1], 'frozen') == '1' then
              return 'FROZEN'
            end
            local storedCode = redis.call('HGET', KEYS[1], 'code')
            if storedCode == ARGV[1] then
              redis.call('DEL', KEYS[1])
              return 'CONSUMED'
            end
            local remaining = redis.call('HINCRBY', KEYS[1], 'remainingAttempts', -1)
            if remaining <= 0 then
              redis.call('HSET', KEYS[1], 'frozen', '1')
              return 'FROZEN'
            end
            return 'INVALID'
            """);

    private final StringRedisTemplate stringRedisTemplate;

    /**
     * 构造 Redis 分布式验证码存储实现。
     *
     * @param stringRedisTemplate 字符串 Redis 操作模板
     */
    public RedisOtpCodeStore(StringRedisTemplate stringRedisTemplate) {
        this.stringRedisTemplate = stringRedisTemplate;
    }

    @Override
    public void checkSendAllowed(
            Long tenantId,
            OtpChannel channel,
            String normalizedTarget,
            String clientIp,
            SolidExtAuthOtpProperties properties
    ) {
        List<String> keys = buildSendKeys(tenantId, channel, normalizedTarget, clientIp, false);
        SolidExtAuthOtpProperties.RateLimit rateLimit = properties.getRateLimit();
        String result = executeScript(
                CHECK_SEND_ALLOWED_SCRIPT,
                keys,
                String.valueOf(rateLimit.getTargetPerHour()),
                String.valueOf(rateLimit.getTargetPerDay()),
                effectiveIpLimit(clientIp, rateLimit.getIpPerHour()),
                effectiveIpLimit(clientIp, rateLimit.getIpPerDay()),
                String.valueOf(properties.getResendCooldownSeconds())
        );
        interpretSendDecision(result, properties.getResendCooldownSeconds());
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
        executeIssueOrSilent(tenantId, channel, normalizedTarget, clientIp, true, code, properties);
    }

    @Override
    public void recordSilentSend(
            Long tenantId,
            OtpChannel channel,
            String normalizedTarget,
            String clientIp,
            SolidExtAuthOtpProperties properties
    ) {
        executeIssueOrSilent(tenantId, channel, normalizedTarget, clientIp, false, "", properties);
    }

    @Override
    public void rollbackIssuedCode(Long tenantId, OtpChannel channel, String normalizedTarget, String expectedCode) {
        if (!StringUtils.hasText(expectedCode)) {
            return;
        }
        String codeKey = buildCodeKey(tenantId, channel, normalizedTarget);
        String cooldownKey = buildCooldownKey(tenantId, channel, normalizedTarget);
        executeScript(ROLLBACK_SCRIPT, List.of(codeKey, cooldownKey), expectedCode);
    }

    @Override
    public OtpVerifyStatus verifyAndConsume(
            Long tenantId,
            OtpChannel channel,
            String normalizedTarget,
            String submittedCode
    ) {
        String codeKey = buildCodeKey(tenantId, channel, normalizedTarget);
        String result = executeScript(
                VERIFY_CONSUME_SCRIPT,
                List.of(codeKey),
                submittedCode != null ? submittedCode : ""
        );
        return switch (result) {
            case RESULT_CONSUMED -> OtpVerifyStatus.CONSUMED;
            case RESULT_FROZEN -> OtpVerifyStatus.FROZEN;
            case RESULT_INVALID -> OtpVerifyStatus.INVALID;
            case RESULT_MISSING -> OtpVerifyStatus.EXPIRED_OR_MISSING;
            default -> throw new BusinessException(
                    ExtAuthOtpResultCode.OTP_STORE_UNAVAILABLE,
                    "验证码核销脚本返回未知状态: " + result
            );
        };
    }

    private void executeIssueOrSilent(
            Long tenantId,
            OtpChannel channel,
            String normalizedTarget,
            String clientIp,
            boolean writeCode,
            String code,
            SolidExtAuthOtpProperties properties
    ) {
        List<String> keys = buildSendKeys(tenantId, channel, normalizedTarget, clientIp, true);
        SolidExtAuthOtpProperties.RateLimit rateLimit = properties.getRateLimit();
        String result = executeScript(
                ISSUE_OR_SILENT_SCRIPT,
                keys,
                String.valueOf(rateLimit.getTargetPerHour()),
                String.valueOf(rateLimit.getTargetPerDay()),
                effectiveIpLimit(clientIp, rateLimit.getIpPerHour()),
                effectiveIpLimit(clientIp, rateLimit.getIpPerDay()),
                String.valueOf(properties.getResendCooldownSeconds()),
                writeCode ? "1" : "0",
                code != null ? code : "",
                String.valueOf(properties.getMaxVerifyAttempts()),
                String.valueOf(properties.getExpireSeconds())
        );
        interpretSendDecision(result, properties.getResendCooldownSeconds());
    }

    private String executeScript(DefaultRedisScript<String> script, List<String> keys, String... args) {
        try {
            String result = stringRedisTemplate.execute(script, keys, (Object[]) args);
            if (!StringUtils.hasText(result)) {
                throw new BusinessException(ExtAuthOtpResultCode.OTP_STORE_UNAVAILABLE);
            }
            return result;
        } catch (DataAccessException ex) {
            throw new BusinessException(ExtAuthOtpResultCode.OTP_STORE_UNAVAILABLE, ex);
        }
    }

    private static void interpretSendDecision(String result, long fallbackCooldown) {
        if (RESULT_OK.equals(result)) {
            return;
        }
        if (RESULT_RATE_LIMIT.equals(result)) {
            throw new BusinessException(ExtAuthOtpResultCode.OTP_RATE_LIMIT_EXCEEDED);
        }
        if (result.startsWith(COOLDOWN_PREFIX)) {
            long retryAfter = parsePositiveLong(result.substring(COOLDOWN_PREFIX.length()), fallbackCooldown);
            throw new OtpCooldownException(retryAfter);
        }
        throw new BusinessException(ExtAuthOtpResultCode.OTP_STORE_UNAVAILABLE);
    }

    private static long parsePositiveLong(String raw, long fallback) {
        try {
            long parsed = Long.parseLong(raw.trim());
            return parsed > 0 ? parsed : fallback;
        } catch (NumberFormatException ex) {
            return fallback;
        }
    }

    private static List<String> buildSendKeys(
            Long tenantId,
            OtpChannel channel,
            String normalizedTarget,
            String clientIp,
            boolean includeCodeKey
    ) {
        String cooldownKey = buildCooldownKey(tenantId, channel, normalizedTarget);
        String targetHourKey = buildTargetRateKey("h", tenantId, channel, normalizedTarget);
        String targetDayKey = buildTargetRateKey("d", tenantId, channel, normalizedTarget);
        String safeIp = StringUtils.hasText(clientIp) ? clientIp.trim() : "none";
        String ipHourKey = KEY_PREFIX + "rate:ip:h:" + safeIp;
        String ipDayKey = KEY_PREFIX + "rate:ip:d:" + safeIp;
        if (!includeCodeKey) {
            return List.of(cooldownKey, targetHourKey, targetDayKey, ipHourKey, ipDayKey);
        }
        return List.of(cooldownKey, targetHourKey, targetDayKey, ipHourKey, ipDayKey,
                buildCodeKey(tenantId, channel, normalizedTarget));
    }

    private static String effectiveIpLimit(String clientIp, int configuredLimit) {
        return StringUtils.hasText(clientIp) ? String.valueOf(configuredLimit) : "0";
    }

    static String buildCodeKey(Long tenantId, OtpChannel channel, String normalizedTarget) {
        return KEY_PREFIX + "code:" + tenantId + ":" + channel.getCode() + ":" + normalizedTarget;
    }

    static String buildCooldownKey(Long tenantId, OtpChannel channel, String normalizedTarget) {
        return KEY_PREFIX + "cooldown:" + tenantId + ":" + channel.getCode() + ":" + normalizedTarget;
    }

    static String buildTargetRateKey(String window, Long tenantId, OtpChannel channel, String normalizedTarget) {
        return KEY_PREFIX + "rate:target:" + window + ":" + tenantId + ":" + channel.getCode() + ":" + normalizedTarget;
    }

    private static DefaultRedisScript<String> createScript(String scriptText) {
        DefaultRedisScript<String> script = new DefaultRedisScript<>();
        script.setScriptText(scriptText);
        script.setResultType(String.class);
        return script;
    }
}
