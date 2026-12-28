package io.github.atengk.solid.ext.member.auth.request;

import jakarta.validation.constraints.NotBlank;
import lombok.Data;
import lombok.ToString;

/**
 * 微信 App（开放平台移动应用）原生登录请求载荷（授权码 {@code code} 排除出 {@code toString()}）。
 *
 * @author Ateng
 * @since 2026-12-28
 */
@Data
public class WxAppLoginRequest {

    /**
     * 微信 SDK 返回的一次性临时授权码
     */
    @NotBlank(message = "微信登录凭证 code 不能为空")
    @ToString.Exclude
    private String code;

    /**
     * 可选微信开放平台移动应用 AppID（未传时按路由上下文选取启用凭据）
     */
    private String appId;

    /**
     * 可选客户端设备类型（优先于 {@code X-App-Platform} 请求头与端点默认值）
     */
    private String deviceType;
}
