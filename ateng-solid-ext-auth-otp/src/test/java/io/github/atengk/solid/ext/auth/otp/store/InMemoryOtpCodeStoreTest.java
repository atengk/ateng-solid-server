package io.github.atengk.solid.ext.auth.otp.store;

import io.github.atengk.boot.core.exception.BusinessException;
import io.github.atengk.solid.ext.auth.otp.enums.ExtAuthOtpResultCode;
import io.github.atengk.solid.ext.auth.otp.enums.OtpChannel;
import io.github.atengk.solid.ext.auth.otp.exception.OtpCooldownException;
import io.github.atengk.solid.ext.auth.otp.properties.SolidExtAuthOtpProperties;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneId;
import java.util.concurrent.atomic.AtomicLong;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * {@link InMemoryOtpCodeStore} 三维隔离、冷却、配额、失败冻结、局部回滚与容量界限单元测试。
 *
 * @author Ateng
 * @since 2026-12-07
 */
class InMemoryOtpCodeStoreTest {

    @Test
    @DisplayName("应当按 (tenantId, channel, target) 三维物理隔离，支持重发覆写与冻结重置")
    void shouldIsolateByTenantChannelAndTargetAndResetAttemptsOnReissue() {
        MutableClock clock = new MutableClock(1_700_000_000_000L);
        InMemoryOtpCodeStore store = new InMemoryOtpCodeStore(clock);
        SolidExtAuthOtpProperties props = defaultProps();

        store.issueCode(1L, OtpChannel.SMS, "13800138000", "10.0.0.1", "111111", props);
        store.issueCode(2L, OtpChannel.SMS, "13800138000", "10.0.0.1", "222222", props);
        store.issueCode(1L, OtpChannel.EMAIL, "alice@example.com", "10.0.0.2", "333333", props);

        assertThat(store.verifyAndConsume(2L, OtpChannel.SMS, "13800138000", "111111"))
                .isEqualTo(OtpVerifyStatus.INVALID);
        assertThat(store.verifyAndConsume(2L, OtpChannel.SMS, "13800138000", "222222"))
                .isEqualTo(OtpVerifyStatus.CONSUMED);
        assertThat(store.verifyAndConsume(2L, OtpChannel.SMS, "13800138000", "222222"))
                .isEqualTo(OtpVerifyStatus.EXPIRED_OR_MISSING);

        // 租户 1 连续错 5 次触发单码冻结
        for (int i = 0; i < 4; i++) {
            assertThat(store.verifyAndConsume(1L, OtpChannel.SMS, "13800138000", "000000"))
                    .isEqualTo(OtpVerifyStatus.INVALID);
        }
        assertThat(store.verifyAndConsume(1L, OtpChannel.SMS, "13800138000", "000000"))
                .isEqualTo(OtpVerifyStatus.FROZEN);
        assertThat(store.verifyAndConsume(1L, OtpChannel.SMS, "13800138000", "111111"))
                .isEqualTo(OtpVerifyStatus.FROZEN);

        // 冷却过后重发新码应重置冻结态与可试次数
        clock.advanceSeconds(61);
        store.issueCode(1L, OtpChannel.SMS, "13800138000", "10.0.0.1", "654321", props);
        assertThat(store.verifyAndConsume(1L, OtpChannel.SMS, "13800138000", "654321"))
                .isEqualTo(OtpVerifyStatus.CONSUMED);
    }

    @Test
    @DisplayName("冷却期抛 112005、超额抛 112006、失败回滚删码保计数、静默分支不落码")
    void shouldHandleCooldownRateLimitRollbackSilentSendAndExpiry() {
        MutableClock clock = new MutableClock(1_700_000_000_000L);
        InMemoryOtpCodeStore store = new InMemoryOtpCodeStore(clock);
        SolidExtAuthOtpProperties props = defaultProps();
        props.getRateLimit().setTargetPerHour(2);

        store.issueCode(0L, OtpChannel.EMAIL, "bob@example.com", "10.0.0.10", "123456", props);

        assertThatThrownBy(() -> store.checkSendAllowed(0L, OtpChannel.EMAIL, "bob@example.com", "10.0.0.10", props))
                .isInstanceOf(OtpCooldownException.class)
                .satisfies(ex -> assertThat(((OtpCooldownException) ex).getRetryAfterSeconds()).isBetween(1L, 60L));

        // 局部回滚后可立即重试，但第 1 次占用的小时配额不退还（第 2 次成功后第 3 次命中 112006）
        store.rollbackIssuedCode(0L, OtpChannel.EMAIL, "bob@example.com", "123456");
        assertThat(store.verifyAndConsume(0L, OtpChannel.EMAIL, "bob@example.com", "123456"))
                .isEqualTo(OtpVerifyStatus.EXPIRED_OR_MISSING);

        store.issueCode(0L, OtpChannel.EMAIL, "bob@example.com", "10.0.0.10", "888888", props);
        clock.advanceSeconds(61);
        assertThatThrownBy(() -> store.checkSendAllowed(0L, OtpChannel.EMAIL, "bob@example.com", "10.0.0.10", props))
                .isInstanceOf(BusinessException.class)
                .satisfies(ex -> assertThat(((BusinessException) ex).getCode())
                        .isEqualTo(ExtAuthOtpResultCode.OTP_RATE_LIMIT_EXCEEDED.getCode()));

        // 防枚举静默分支写冷却但不写入任何验证码
        store.recordSilentSend(0L, OtpChannel.SMS, "13900139000", "10.0.0.11", props);
        assertThatThrownBy(() -> store.checkSendAllowed(0L, OtpChannel.SMS, "13900139000", "10.0.0.11", props))
                .isInstanceOf(OtpCooldownException.class);
        assertThat(store.verifyAndConsume(0L, OtpChannel.SMS, "13900139000", "888888"))
                .isEqualTo(OtpVerifyStatus.EXPIRED_OR_MISSING);

        // 过期失效校验
        clock.advanceSeconds(props.getExpireSeconds() + 1L);
        assertThat(store.verifyAndConsume(0L, OtpChannel.EMAIL, "bob@example.com", "888888"))
                .isEqualTo(OtpVerifyStatus.EXPIRED_OR_MISSING);
    }

    @Test
    @DisplayName("超出 in-memory-max-entries 上限应当淘汰最早条目维持有界容量")
    void shouldEvictOldestEntriesWhenBoundedCapacityReached() {
        MutableClock clock = new MutableClock(1_700_000_000_000L);
        InMemoryOtpCodeStore store = new InMemoryOtpCodeStore(clock);
        SolidExtAuthOtpProperties props = defaultProps();
        props.setInMemoryMaxEntries(2);

        store.issueCode(0L, OtpChannel.SMS, "13800000001", "10.0.0.1", "111111", props);
        store.issueCode(0L, OtpChannel.SMS, "13800000002", "10.0.0.1", "222222", props);
        store.issueCode(0L, OtpChannel.SMS, "13800000003", "10.0.0.1", "333333", props);

        assertThat(store.verifyAndConsume(0L, OtpChannel.SMS, "13800000001", "111111"))
                .isEqualTo(OtpVerifyStatus.EXPIRED_OR_MISSING);
        assertThat(store.verifyAndConsume(0L, OtpChannel.SMS, "13800000003", "333333"))
                .isEqualTo(OtpVerifyStatus.CONSUMED);
    }

    private static SolidExtAuthOtpProperties defaultProps() {
        SolidExtAuthOtpProperties props = new SolidExtAuthOtpProperties();
        props.setEnabled(true);
        return props;
    }

    private static final class MutableClock extends Clock {
        private final AtomicLong millis;

        private MutableClock(long initialMillis) {
            this.millis = new AtomicLong(initialMillis);
        }

        private void advanceSeconds(long seconds) {
            millis.addAndGet(seconds * 1000L);
        }

        @Override
        public ZoneId getZone() {
            return ZoneId.of("UTC");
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
