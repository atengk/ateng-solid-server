package io.github.atengk.solid.ext.auth.otp.exception;

import io.github.atengk.boot.core.exception.BusinessException;
import io.github.atengk.solid.ext.auth.otp.enums.ExtAuthOtpResultCode;
import lombok.Getter;

import java.io.Serial;

/**
 * 验证码重发冷却异常（绑定错误码 {@code 112005}），携带剩余等待秒数供全局异常定制器透传给前端恢复倒计时。
 *
 * @author Ateng
 * @since 2026-12-07
 */
@Getter
public class OtpCooldownException extends BusinessException {

    @Serial
    private static final long serialVersionUID = 1L;

    /**
     * 距离下次允许发送的剩余冷却秒数（最小为 1）
     */
    private final long retryAfterSeconds;

    /**
     * 构造携带冷却剩余秒数的业务异常。
     *
     * @param retryAfterSeconds 剩余冷却秒数（小于 1 时自动保底修正为 1）
     */
    public OtpCooldownException(long retryAfterSeconds) {
        this(clampRetryAfter(retryAfterSeconds), true);
    }

    private OtpCooldownException(long safeSeconds, boolean ignoredMarker) {
        super(
                ExtAuthOtpResultCode.OTP_SEND_COOLDOWN,
                String.format("验证码发送过于频繁，请 %d 秒后再试", safeSeconds)
        );
        this.retryAfterSeconds = safeSeconds;
    }

    private static long clampRetryAfter(long retryAfterSeconds) {
        return Math.max(1L, retryAfterSeconds);
    }
}
