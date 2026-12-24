package io.github.atengk.solid.ext.member.storage.support;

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

import java.util.List;
import java.util.Objects;

/**
 * 面向 Cloud 微服务态（{@code cloud-system} 未挂载 {@code ext-member-auth}）的只读共享 Redis 短信验证码核销存储：
 * 使用与 {@code RedisMemberSmsOtpStore} 逐字节一致的 {@link MemberSmsKeys#codeKey} 与单键 Lua 核销脚本，消除反向 RPC。
 *
 * @author Ateng
 * @since 2026-12-24
 */
@Slf4j
public class RedisReadOnlyMemberSmsOtpStore implements MemberSmsOtpStore {

    /**
     * 与 {@code ext-member-auth} 的 {@code RedisMemberSmsOtpStore} 保持逐字节一致的单键核销脚本：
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

    private static final DefaultRedisScript<Long> VERIFY_CONSUME_SCRIPT = buildLongScript(VERIFY_CONSUME_LUA);

    private final StringRedisTemplate stringRedisTemplate;

    public RedisReadOnlyMemberSmsOtpStore(StringRedisTemplate stringRedisTemplate) {
        this.stringRedisTemplate = Objects.requireNonNull(stringRedisTemplate, "stringRedisTemplate 不能为空");
    }

    @Override
    public void checkSendAllowed(
            Long tenantId,
            MemberSmsScene scene,
            String normalizedPhone,
            String clientIp,
            SolidExtMemberProperties properties
    ) {
        throw new UnsupportedOperationException("只读会员短信核销存储不支持发码写入，请调用 ext-member-auth");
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
        throw new UnsupportedOperationException("只读会员短信核销存储不支持发码写入，请调用 ext-member-auth");
    }

    @Override
    public void rollbackIssuedCode(
            Long tenantId,
            MemberSmsScene scene,
            String normalizedPhone,
            String expectedCode
    ) {
        throw new UnsupportedOperationException("只读会员短信核销存储不支持发码写入，请调用 ext-member-auth");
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
            if (result == null || result == 0L) {
                return MemberSmsVerifyStatus.EXPIRED_OR_MISSING;
            }
            if (result == 1L) {
                return MemberSmsVerifyStatus.CONSUMED;
            }
            if (result == 2L) {
                return MemberSmsVerifyStatus.INVALID;
            }
            return MemberSmsVerifyStatus.FROZEN;
        } catch (RuntimeException ex) {
            log.error("只读核销会员短信验证码异常（Fail-Closed）: tenantId={}, scene={}", tenantId, scene, ex);
            throw new BusinessException(ExtMemberResultCode.SMS_CODE_INVALID);
        }
    }

    private static DefaultRedisScript<Long> buildLongScript(String lua) {
        DefaultRedisScript<Long> script = new DefaultRedisScript<>();
        script.setScriptText(lua);
        script.setResultType(Long.class);
        return script;
    }
}
