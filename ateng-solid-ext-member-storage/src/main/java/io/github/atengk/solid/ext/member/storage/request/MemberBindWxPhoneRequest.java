package io.github.atengk.solid.ext.member.storage.request;

import jakarta.validation.constraints.NotBlank;
import lombok.Data;
import lombok.ToString;

/**
 * C 端会员微信快速验证绑定手机号请求载荷。
 *
 * @author Ateng
 * @since 2026-12-24
 */
@Data
public class MemberBindWxPhoneRequest {

    /**
     * 微信手机号快速验证临时凭证
     */
    @NotBlank(message = "微信手机号凭证 phoneCode 不能为空")
    @ToString.Exclude
    private String phoneCode;

    /**
     * 可选终端小程序 AppID（优先取请求头 {@code X-Mp-App-Id}，缺省取本字段）
     */
    private String appId;
}
