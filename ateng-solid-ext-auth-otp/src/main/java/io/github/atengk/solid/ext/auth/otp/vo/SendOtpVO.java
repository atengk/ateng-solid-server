package io.github.atengk.solid.ext.auth.otp.vo;

import com.fasterxml.jackson.annotation.JsonFormat;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.io.Serial;
import java.io.Serializable;

/**
 * 匿名发码端点（{@code POST /admin/ext/auth-otp/send}）响应视图（严禁回传验证码明文或账号存在与否标识）。
 *
 * @author Ateng
 * @since 2026-12-07
 */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class SendOtpVO implements Serializable {

    @Serial
    private static final long serialVersionUID = 1L;

    /**
     * 脱敏展示后的接收目标（如 {@code 138****8000} 或 {@code a***@example.com}）
     */
    private String maskedTarget;

    /**
     * 本次验证码有效时长（秒）
     */
    @JsonFormat(shape = JsonFormat.Shape.NUMBER)
    private long expireSeconds;

    /**
     * 下次允许重发的冷却间隔（秒）
     */
    @JsonFormat(shape = JsonFormat.Shape.NUMBER)
    private long resendCooldownSeconds;
}
