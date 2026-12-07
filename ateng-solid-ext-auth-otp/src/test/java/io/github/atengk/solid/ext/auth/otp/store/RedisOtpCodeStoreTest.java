package io.github.atengk.solid.ext.auth.otp.store;

import io.github.atengk.boot.core.exception.BusinessException;
import io.github.atengk.solid.ext.auth.otp.enums.ExtAuthOtpResultCode;
import io.github.atengk.solid.ext.auth.otp.enums.OtpChannel;
import io.github.atengk.solid.ext.auth.otp.exception.OtpCooldownException;
import io.github.atengk.solid.ext.auth.otp.properties.SolidExtAuthOtpProperties;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.dao.QueryTimeoutException;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.script.RedisScript;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * {@link RedisOtpCodeStore} Lua 键空间契约、状态码映射与 Fail-Closed 异常语义单元测试。
 *
 * @author Ateng
 * @since 2026-12-07
 */
class RedisOtpCodeStoreTest {

    @Test
    @DisplayName("应当正确映射冷却 COOLDOWN:<sec>、频控 RATE_LIMIT 与 4 种 Lua 核销状态")
    @SuppressWarnings("unchecked")
    void shouldInterpretLuaScriptResponsesAccurately() {
        StringRedisTemplate redisTemplate = mock(StringRedisTemplate.class);
        RedisOtpCodeStore store = new RedisOtpCodeStore(redisTemplate);
        SolidExtAuthOtpProperties props = new SolidExtAuthOtpProperties();

        when(redisTemplate.execute(any(RedisScript.class), anyList(), any(Object[].class)))
                .thenReturn("COOLDOWN:42", "RATE_LIMIT", "CONSUMED", "INVALID", "FROZEN", "MISSING");

        assertThatThrownBy(() -> store.checkSendAllowed(10L, OtpChannel.SMS, "13800138000", "10.0.0.1", props))
                .isInstanceOf(OtpCooldownException.class)
                .satisfies(ex -> assertThat(((OtpCooldownException) ex).getRetryAfterSeconds()).isEqualTo(42L));

        assertThatThrownBy(() -> store.issueCode(10L, OtpChannel.SMS, "13800138000", "10.0.0.1", "123456", props))
                .isInstanceOf(BusinessException.class)
                .satisfies(ex -> assertThat(((BusinessException) ex).getCode())
                        .isEqualTo(ExtAuthOtpResultCode.OTP_RATE_LIMIT_EXCEEDED.getCode()));

        assertThat(store.verifyAndConsume(10L, OtpChannel.SMS, "13800138000", "123456"))
                .isEqualTo(OtpVerifyStatus.CONSUMED);
        assertThat(store.verifyAndConsume(10L, OtpChannel.SMS, "13800138000", "000000"))
                .isEqualTo(OtpVerifyStatus.INVALID);
        assertThat(store.verifyAndConsume(10L, OtpChannel.SMS, "13800138000", "123456"))
                .isEqualTo(OtpVerifyStatus.FROZEN);
        assertThat(store.verifyAndConsume(10L, OtpChannel.SMS, "13800138000", "123456"))
                .isEqualTo(OtpVerifyStatus.EXPIRED_OR_MISSING);
    }

    @Test
    @DisplayName("Redis 抛出 DataAccessException 时必须严格 Fail-Closed 抛出 112009，且回滚精确锁定 code 与 cooldown 键")
    @SuppressWarnings("unchecked")
    void shouldFailClosedWith112009OnRedisExceptionAndRollbackWithExactKeys() {
        StringRedisTemplate redisTemplate = mock(StringRedisTemplate.class);
        RedisOtpCodeStore store = new RedisOtpCodeStore(redisTemplate);
        SolidExtAuthOtpProperties props = new SolidExtAuthOtpProperties();

        when(redisTemplate.execute(any(RedisScript.class), anyList(), any(Object[].class)))
                .thenThrow(new QueryTimeoutException("Redis connection timeout"));

        assertThatThrownBy(() -> store.checkSendAllowed(2001L, OtpChannel.EMAIL, "alice@example.com", "1.1.1.1", props))
                .isInstanceOf(BusinessException.class)
                .satisfies(ex -> assertThat(((BusinessException) ex).getCode())
                        .isEqualTo(ExtAuthOtpResultCode.OTP_STORE_UNAVAILABLE.getCode()));

        assertThatThrownBy(() -> store.verifyAndConsume(2001L, OtpChannel.EMAIL, "alice@example.com", "123456"))
                .isInstanceOf(BusinessException.class)
                .satisfies(ex -> assertThat(((BusinessException) ex).getCode())
                        .isEqualTo(ExtAuthOtpResultCode.OTP_STORE_UNAVAILABLE.getCode()));

        StringRedisTemplate rollbackTemplate = mock(StringRedisTemplate.class);
        when(rollbackTemplate.execute(any(RedisScript.class), anyList(), any(Object[].class)))
                .thenReturn("ROLLED_BACK");
        RedisOtpCodeStore rollbackStore = new RedisOtpCodeStore(rollbackTemplate);
        rollbackStore.rollbackIssuedCode(2001L, OtpChannel.EMAIL, "alice@example.com", "654321");

        verify(rollbackTemplate).execute(
                any(RedisScript.class),
                org.mockito.ArgumentMatchers.eq(List.of(
                        "solid:ext:auth-otp:code:2001:email:alice@example.com",
                        "solid:ext:auth-otp:cooldown:2001:email:alice@example.com"
                )),
                org.mockito.ArgumentMatchers.eq("654321")
        );
    }
}
