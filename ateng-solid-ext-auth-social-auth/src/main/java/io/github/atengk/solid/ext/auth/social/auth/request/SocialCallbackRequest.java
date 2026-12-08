package io.github.atengk.solid.ext.auth.social.auth.request;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import lombok.Data;

/**
 * 第三方社交授权回调换码与分流校验请求体。
 *
 * @author Ateng
 * @since 2026-12-08
 */
@Data
public class SocialCallbackRequest {

    /**
     * 防伪状态令牌（必填）
     */
    @NotBlank(message = "授权状态参数不能为空")
    @Size(max = 256, message = "授权状态参数长度不能超过 256 位")
    private String state;

    /**
     * 标准 OAuth2 / OIDC 授权码
     */
    @Size(max = 1024, message = "授权码长度不能超过 1024 位")
    private String code;

    /**
     * 钉钉授权回调兼容授权码参数（{@code authCode}）
     */
    @Size(max = 1024, message = "授权码长度不能超过 1024 位")
    private String authCode;

    /**
     * 第三方平台回调返回的错误标识（如用户拒绝或取消授权 access_denied）
     */
    @Size(max = 128, message = "授权错误码长度不能超过 128 位")
    private String error;

    /**
     * 第三方平台回调返回的错误说明
     */
    @Size(max = 512, message = "授权错误描述长度不能超过 512 位")
    private String errorDescription;

    /**
     * 可选渠道标识校验值（缺省时由服务端从 state 上下文安全还原）
     */
    @Size(max = 64, message = "社交渠道标识长度不能超过 64 位")
    private String providerKey;
}
