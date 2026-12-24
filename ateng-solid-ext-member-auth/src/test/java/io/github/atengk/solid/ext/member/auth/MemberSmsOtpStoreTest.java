package io.github.atengk.solid.ext.member.auth;

import io.github.atengk.boot.core.exception.BusinessException;
import io.github.atengk.solid.ext.member.api.enums.MemberSmsScene;
import io.github.atengk.solid.ext.member.api.enums.MemberSmsVerifyStatus;
import io.github.atengk.solid.ext.member.api.properties.SolidExtMemberProperties;
import io.github.atengk.solid.ext.member.api.result.ExtMemberResultCode;
import io.github.atengk.solid.ext.member.api.store.MemberSmsKeys;
import io.github.atengk.solid.ext.member.auth.store.InMemoryMemberSmsOtpStore;
import io.github.atengk.solid.ext.member.auth.store.RedisMemberSmsOtpStore;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.data.redis.RedisConnectionFailureException;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.ValueOperations;
import org.springframework.data.redis.core.script.RedisScript;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.List;
import java.util.concurrent.atomic.AtomicLong;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * {@link InMemoryMemberSmsOtpStore} 与 {@link RedisMemberSmsOtpStore} 单元测：
 * 覆盖场景/租户隔离、冷却、手机号/IP 分级配额、试错作废、一次性消费、回滚不退配额与 Fail-Closed。
 *
 * @author Ateng
 * @since 2026-12-24
 */
class MemberSmsOtpStoreTest {

    private static SolidExtMemberProperties buildProps() {
        SolidExtMemberProperties props = new SolidExtMemberProperties();
        props.setEnabled(true);
        props.getSms().setEnabled(true);
        props.getSms().setResendCooldownSeconds(60);
        props.getSms().setExpireSeconds(300);
        props.getSms().setMaxVerifyAttempts(3);
        props.getSms().setInMemoryMaxEntries(100);
        props.getSms().getRateLimit().setPhoneHourlyLimit(2);
        props.getSms().getRateLimit().setPhoneDailyLimit(3);
        props.getSms().getRateLimit().setIpHourlyLimit(2);
        props.getSms().getRateLimit().setIpDailyLimit(3);
        return props;
    }

    @Test
    @DisplayName("内存存储应按场景与租户隔离，并支持冷却、一次性核销及防重放")
    void inMemoryShouldIsolateScenesTenantsAndConsumeOnce() {
        MutableClock clock = new MutableClock();
        InMemoryMemberSmsOtpStore store = new InMemoryMemberSmsOtpStore(100, clock);
        SolidExtMemberProperties props = buildProps();

        store.issueCode(1L, MemberSmsScene.LOGIN, "13800138000", "10.0.0.1", "111111", props);
        // 相同租户同场景冷却期内拒绝
        assertThatThrownBy(() -> store.checkSendAllowed(1L, MemberSmsScene.LOGIN, "13800138000", "10.0.0.1", props))
                .isInstanceOf(BusinessException.class)
                .extracting("code")
                .isEqualTo(ExtMemberResultCode.SMS_RATE_LIMITED.getCode());

        // 不同场景可独立发码（共享同一手机小时配额上限 2）
        store.issueCode(1L, MemberSmsScene.BIND_PHONE, "13800138000", "10.0.0.1", "222222", props);
        // 跨租户核销无法命中租户 1 的码
        assertThat(store.verifyAndConsume(2L, MemberSmsScene.LOGIN, "13800138000", "111111"))
                .isEqualTo(MemberSmsVerifyStatus.EXPIRED_OR_MISSING);
        // 场景隔离：LOGIN 码不能核销 BIND_PHONE
        assertThat(store.verifyAndConsume(1L, MemberSmsScene.BIND_PHONE, "13800138000", "111111"))
                .isEqualTo(MemberSmsVerifyStatus.INVALID);
        // 正确核销一次成功，再次提交视为过期缺失
        assertThat(store.verifyAndConsume(1L, MemberSmsScene.LOGIN, "13800138000", "111111"))
                .isEqualTo(MemberSmsVerifyStatus.CONSUMED);
        assertThat(store.verifyAndConsume(1L, MemberSmsScene.LOGIN, "13800138000", "111111"))
                .isEqualTo(MemberSmsVerifyStatus.EXPIRED_OR_MISSING);
    }

    @Test
    @DisplayName("内存存储连续试错归零后应作废验证码并返回 FROZEN")
    void inMemoryShouldFreezeAfterMaxAttempts() {
        MutableClock clock = new MutableClock();
        InMemoryMemberSmsOtpStore store = new InMemoryMemberSmsOtpStore(100, clock);
        SolidExtMemberProperties props = buildProps();
        props.getSms().setMaxVerifyAttempts(3);

        store.issueCode(0L, MemberSmsScene.LOGIN, "13800138001", "10.0.0.2", "654321", props);
        assertThat(store.verifyAndConsume(0L, MemberSmsScene.LOGIN, "13800138001", "000000"))
                .isEqualTo(MemberSmsVerifyStatus.INVALID);
        assertThat(store.verifyAndConsume(0L, MemberSmsScene.LOGIN, "13800138001", "000000"))
                .isEqualTo(MemberSmsVerifyStatus.INVALID);
        assertThat(store.verifyAndConsume(0L, MemberSmsScene.LOGIN, "13800138001", "000000"))
                .isEqualTo(MemberSmsVerifyStatus.FROZEN);
        // 作废后即使提交正确验证码也不可通过
        assertThat(store.verifyAndConsume(0L, MemberSmsScene.LOGIN, "13800138001", "654321"))
                .isEqualTo(MemberSmsVerifyStatus.EXPIRED_OR_MISSING);
    }

    @Test
    @DisplayName("内存存储发信回滚仅删同码与冷却，严禁退还小时/日防刷配额")
    void inMemoryRollbackShouldNotRefundRateLimitQuota() {
        MutableClock clock = new MutableClock();
        InMemoryMemberSmsOtpStore store = new InMemoryMemberSmsOtpStore(100, clock);
        SolidExtMemberProperties props = buildProps();
        props.getSms().getRateLimit().setPhoneHourlyLimit(2);
        props.getSms().getRateLimit().setPhoneDailyLimit(2);
        props.getSms().getRateLimit().setIpHourlyLimit(10);
        props.getSms().getRateLimit().setIpDailyLimit(10);

        store.issueCode(0L, MemberSmsScene.LOGIN, "13800138002", "10.0.0.3", "123456", props);
        // 传入错误期望码不会误删
        store.rollbackIssuedCode(0L, MemberSmsScene.LOGIN, "13800138002", "999999");
        assertThatThrownBy(() -> store.checkSendAllowed(0L, MemberSmsScene.LOGIN, "13800138002", "10.0.0.3", props))
                .isInstanceOf(BusinessException.class)
                .extracting("code")
                .isEqualTo(ExtMemberResultCode.SMS_RATE_LIMITED.getCode());

        // 传入正确期望码后删除本码与冷却，但配额计数仍为 1
        store.rollbackIssuedCode(0L, MemberSmsScene.LOGIN, "13800138002", "123456");
        assertThat(store.verifyAndConsume(0L, MemberSmsScene.LOGIN, "13800138002", "123456"))
                .isEqualTo(MemberSmsVerifyStatus.EXPIRED_OR_MISSING);
        // 冷却已解除，允许消耗第 2 次配额
        store.issueCode(0L, MemberSmsScene.LOGIN, "13800138002", "10.0.0.3", "654321", props);
        store.rollbackIssuedCode(0L, MemberSmsScene.LOGIN, "13800138002", "654321");
        // 若配额被错误退还则此处会通过；正确语义必须被 127019 拦截
        assertThatThrownBy(() -> store.checkSendAllowed(0L, MemberSmsScene.LOGIN, "13800138002", "10.0.0.3", props))
                .isInstanceOf(BusinessException.class)
                .extracting("code")
                .isEqualTo(ExtMemberResultCode.SMS_RATE_LIMITED.getCode());
    }

    @Test
    @DisplayName("内存存储超出容量上限后应按 LRU 自动淘汰")
    void inMemoryShouldEvictEldestBeyondMaxEntries() {
        MutableClock clock = new MutableClock();
        InMemoryMemberSmsOtpStore store = new InMemoryMemberSmsOtpStore(100, clock);
        SolidExtMemberProperties props = buildProps();
        props.getSms().getRateLimit().setIpHourlyLimit(500);
        props.getSms().getRateLimit().setIpDailyLimit(500);

        for (int i = 0; i < 120; i++) {
            String phone = String.format("1380000%04d", i);
            store.issueCode(0L, MemberSmsScene.LOGIN, phone, "10.0.0.9", "123456", props);
        }
        assertThat(store.codeEntryCount()).isEqualTo(100);
    }

    @Test
    @SuppressWarnings("unchecked")
    @DisplayName("Redis 存储应使用 MemberSmsKeys 单键 Lua 映射核销状态并在异常时 Fail-Closed")
    void redisStoreShouldMapLuaStatesAndFailClosed() {
        StringRedisTemplate redis = mock(StringRedisTemplate.class);
        ValueOperations<String, String> valueOps = mock(ValueOperations.class);
        when(redis.opsForValue()).thenReturn(valueOps);
        Clock fixedClock = Clock.fixed(Instant.parse("2026-12-24T12:00:00Z"), ZoneOffset.UTC);
        RedisMemberSmsOtpStore store = new RedisMemberSmsOtpStore(redis, fixedClock);

        String expectedCodeKey = MemberSmsKeys.codeKey(MemberSmsScene.LOGIN, 10L, "13800138000");
        String expectedCooldownKey = MemberSmsKeys.cooldownKey(MemberSmsScene.LOGIN, 10L, "13800138000");

        when(redis.execute(any(RedisScript.class), eq(List.of(expectedCodeKey)), eq("123456")))
                .thenReturn(1L, 2L, 3L, 0L);
        assertThat(store.verifyAndConsume(10L, MemberSmsScene.LOGIN, "13800138000", "123456"))
                .isEqualTo(MemberSmsVerifyStatus.CONSUMED);
        assertThat(store.verifyAndConsume(10L, MemberSmsScene.LOGIN, "13800138000", "123456"))
                .isEqualTo(MemberSmsVerifyStatus.INVALID);
        assertThat(store.verifyAndConsume(10L, MemberSmsScene.LOGIN, "13800138000", "123456"))
                .isEqualTo(MemberSmsVerifyStatus.FROZEN);
        assertThat(store.verifyAndConsume(10L, MemberSmsScene.LOGIN, "13800138000", "123456"))
                .isEqualTo(MemberSmsVerifyStatus.EXPIRED_OR_MISSING);

        // 回滚脚本返回 1 时仅删 cooldownKey，不触碰任何配额键
        when(redis.execute(any(RedisScript.class), eq(List.of(expectedCodeKey)), eq("888888")))
                .thenReturn(1L);
        store.rollbackIssuedCode(10L, MemberSmsScene.LOGIN, "13800138000", "888888");
        verify(redis).delete(expectedCooldownKey);
        verify(redis, never()).delete(MemberSmsKeys.phoneHourlyRateKey(10L, "13800138000", "2026122412"));

        // Redis 故障 Fail-Closed
        when(redis.execute(any(RedisScript.class), anyList(), anyString()))
                .thenThrow(new RedisConnectionFailureException("down"));
        assertThatThrownBy(() -> store.verifyAndConsume(10L, MemberSmsScene.LOGIN, "13800138000", "123456"))
                .isInstanceOf(BusinessException.class)
                .extracting("code")
                .isEqualTo(ExtMemberResultCode.SMS_CODE_INVALID.getCode());

        SolidExtMemberProperties props = buildProps();
        when(redis.hasKey(anyString())).thenThrow(new RedisConnectionFailureException("down"));
        assertThatThrownBy(() -> store.checkSendAllowed(10L, MemberSmsScene.LOGIN, "13800138000", "10.0.0.1", props))
                .isInstanceOf(BusinessException.class)
                .extracting("code")
                .isEqualTo(ExtMemberResultCode.SMS_SEND_FAILED.getCode());
    }

    private static final class MutableClock extends Clock {
        private final AtomicLong millis = new AtomicLong(Instant.parse("2026-12-24T12:00:00Z").toEpochMilli());

        @Override
        public ZoneId getZone() {
            return ZoneOffset.UTC;
        }

        @Override
        public Clock withZone(ZoneId zone) {
            return this;
        }

        @Override
        public Instant instant() {
            return Instant.ofEpochMilli(millis.get());
        }
    }
}
