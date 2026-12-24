package io.github.atengk.solid.ext.member.auth.request;

import jakarta.validation.constraints.NotBlank;
import lombok.Data;
import lombok.ToString;

/**
 * C 端会员短信验证码登录请求载荷。
 *
 * @author Ateng
 * @since 2026-12-24
 */
@Data
public class SmsLoginRequest {

    /**
     * 登录手机号
     */
    @NotBlank(message = "手机号不能为空")
    @ToString.Exclude
    private String phone;

    /**
     * 一次性短信验证码
     */
    @NotBlank(message = "验证码不能为空")
    @ToString.Exclude
    private String code;

    /**
     * 客户端设备类型（如 {@code H5} / {@code MP-WEIXIN}）
     */
    private String deviceType;
}
