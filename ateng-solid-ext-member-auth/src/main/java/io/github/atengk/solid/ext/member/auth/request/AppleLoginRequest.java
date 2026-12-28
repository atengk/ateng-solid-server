package io.github.atengk.solid.ext.member.auth.request;

import jakarta.validation.constraints.NotBlank;
import lombok.Data;
import lombok.ToString;

/**
 * Sign in with Apple 原生登录请求载荷（令牌、授权码与 nonce 排除出 {@code toString()}）。
 *
 * @author Ateng
 * @since 2026-12-28
 */
@Data
public class AppleLoginRequest {

    /**
     * Apple 原生签发的 RS256 身份令牌 JWT
     */
    @NotBlank(message = "Apple 身份令牌 identityToken 不能为空")
    @ToString.Exclude
    private String identityToken;

    /**
     * 可选 Apple 一次性授权码（用于换取注销吊销专用 {@code refresh_token}）
     */
    @ToString.Exclude
    private String authorizationCode;

    /**
     * 可选原始 nonce（服务端执行 SHA-256 十六进制摘要校验）
     */
    @ToString.Exclude
    private String rawNonce;

    /**
     * 可选已摘要或原始声明 nonce
     */
    @ToString.Exclude
    private String nonce;

    /**
     * 可选首次授权时上送的显示昵称（服务端裁剪至 64 字符内）
     */
    private String nickname;

    /**
     * 可选 Apple Bundle ID / Services ID（未传时按路由上下文选取启用凭据）
     */
    private String appId;

    /**
     * 可选客户端设备类型（优先于 {@code X-App-Platform} 请求头与端点默认值）
     */
    private String deviceType;
}
