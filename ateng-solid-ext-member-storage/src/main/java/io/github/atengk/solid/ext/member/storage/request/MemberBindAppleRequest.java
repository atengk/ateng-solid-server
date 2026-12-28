package io.github.atengk.solid.ext.member.storage.request;

import jakarta.validation.constraints.NotBlank;
import lombok.Data;
import lombok.ToString;

/**
 * C 端已登录会员绑定 Sign in with Apple 请求载荷。
 *
 * @author Ateng
 * @since 2026-12-28
 */
@Data
public class MemberBindAppleRequest {

    /**
     * Apple 原生返回的 RS256 身份令牌 JWT
     */
    @NotBlank(message = "Apple 身份令牌不能为空")
    @ToString.Exclude
    private String identityToken;

    /**
     * 可选一次性授权码（当服务端已配置完整 {@code .p8} 密钥时用于换取注销吊销专用 {@code refresh_token}）
     */
    @ToString.Exclude
    private String authorizationCode;

    /**
     * 可选原始 nonce（由底座按 SHA-256 摘要校验令牌声明）
     */
    @ToString.Exclude
    private String rawNonce;

    /**
     * 可选已摘要声明 nonce
     */
    @ToString.Exclude
    private String nonce;

    /**
     * 可选指定 Apple 客户端 Bundle ID / Services ID（留空自动按当前路由上下文解析默认启用客户端）
     */
    private String appId;
}
