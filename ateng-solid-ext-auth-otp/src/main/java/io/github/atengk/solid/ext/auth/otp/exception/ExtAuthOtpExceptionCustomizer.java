package io.github.atengk.solid.ext.auth.otp.exception;

import io.github.atengk.boot.core.model.Result;
import io.github.atengk.boot.web.handler.GlobalExceptionCustomizer;
import io.github.atengk.solid.ext.auth.otp.enums.ExtAuthOtpResultCode;
import io.github.atengk.solid.ext.auth.otp.vo.OtpCooldownDetailVO;

/**
 * 验证码重发冷却异常定制器：将 {@link OtpCooldownException} 序列化为携带结构化剩余秒数的 {@code 112005} 响应。
 *
 * @author Ateng
 * @since 2026-12-07
 */
public class ExtAuthOtpExceptionCustomizer implements GlobalExceptionCustomizer {

    @Override
    public Result<?> customize(Throwable throwable) {
        if (throwable instanceof OtpCooldownException cooldownException) {
            OtpCooldownDetailVO detail = OtpCooldownDetailVO.builder()
                    .retryAfterSeconds(cooldownException.getRetryAfterSeconds())
                    .build();
            return new Result<>(
                    ExtAuthOtpResultCode.OTP_SEND_COOLDOWN.getCode(),
                    cooldownException.getMsg(),
                    detail
            );
        }
        return null;
    }
}
