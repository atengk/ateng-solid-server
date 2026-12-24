package io.github.atengk.solid.ext.member.auth.request;

import jakarta.validation.constraints.NotBlank;
import lombok.Data;
import lombok.ToString;

/**
 * 微信小程序登录请求载荷（敏感换码凭证排除出 {@code toString()}）。
 *
 * @author Ateng
 * @since 2026-12-24
 */
@Data
public class WxMpLoginRequest {

    /**
     * 微信 {@code wx.login()} 临时登录凭证
     */
    @NotBlank(message = "微信登录凭证 jsCode 不能为空")
    @ToString.Exclude
    private String jsCode;

    /**
     * 可选微信手机号快速验证临时凭证
     */
    @ToString.Exclude
    private String phoneCode;

    /**
     * 可选终端小程序 AppID（优先取请求头 {@code X-Mp-App-Id}，缺省取本字段）
     */
    private String appId;
}
