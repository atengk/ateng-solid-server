package io.github.atengk.solid.ext.member.storage.request;

import jakarta.validation.constraints.NotBlank;
import lombok.Data;
import lombok.ToString;

/**
 * C 端会员通过短信验证码自助绑定或更换手机号请求载荷。
 *
 * @author Ateng
 * @since 2026-12-24
 */
@Data
public class MemberBindPhoneRequest {

    /**
     * 目标手机号
     */
    @NotBlank(message = "手机号不能为空")
    @ToString.Exclude
    private String phone;

    /**
     * {@code BIND_PHONE} 场景一次性短信验证码
     */
    @NotBlank(message = "验证码不能为空")
    @ToString.Exclude
    private String code;
}
