package io.github.atengk.solid.ext.member.auth.request;

import jakarta.validation.constraints.NotBlank;
import lombok.Data;
import lombok.ToString;

/**
 * C 端会员短信验证码发送请求载荷。
 *
 * @author Ateng
 * @since 2026-12-24
 */
@Data
public class SmsSendRequest {

    /**
     * 接收短信的手机号
     */
    @NotBlank(message = "手机号不能为空")
    @ToString.Exclude
    private String phone;

    /**
     * 业务场景（{@code LOGIN} 或 {@code BIND_PHONE}，默认 {@code LOGIN}）
     */
    private String scene;
}
