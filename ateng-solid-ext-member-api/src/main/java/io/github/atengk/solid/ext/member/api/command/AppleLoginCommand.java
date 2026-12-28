package io.github.atengk.solid.ext.member.api.command;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;
import lombok.ToString;

import java.io.Serial;
import java.io.Serializable;

/**
 * Sign in with Apple 原生登录/建档跨切片远程命令对象（令牌、授权码与 nonce 均排除出 {@code toString()}）。
 *
 * @author Ateng
 * @since 2026-12-28
 */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class AppleLoginCommand implements Serializable {

    @Serial
    private static final long serialVersionUID = 1L;

    /**
     * 通用多端客户端 AppID（来源于请求头 {@code X-Client-App-Id}，可空）
     */
    private String clientAppId;

    /**
     * 通用多端客户端渠道类型（来源于请求头 {@code X-Client-Channel}，缺省按 {@code MOBILE_APP}）
     */
    private String clientChannel;

    /**
     * 请求携带的目标租户ID（来源于 {@code X-Tenant-Id}，可空）
     */
    private String requestedTenantId;

    /**
     * 可选 Apple Bundle ID / Services ID（未传时按路由上下文自动选取启用凭据）
     */
    private String appId;

    /**
     * Apple 原生签发的 RS256 身份令牌 JWT
     */
    @ToString.Exclude
    private String identityToken;

    /**
     * 可选 Apple 一次性授权码（配置完整 {@code .p8} 三件套时用于换取注销用 {@code refresh_token}）
     */
    @ToString.Exclude
    private String authorizationCode;

    /**
     * 可选原始 nonce（服务端执行 SHA-256 十六进制摘要比对）
     */
    @ToString.Exclude
    private String rawNonce;

    /**
     * 可选已摘要或原始声明 nonce（与令牌内 {@code nonce} 声明常量时间比对）
     */
    @ToString.Exclude
    private String nonce;

    /**
     * 可选首次授权时由客户端上送的用户显示昵称（服务端裁剪至 64 字符内）
     */
    private String nickname;

    /**
     * 推导后的客户端设备类型（如 {@code APP-IOS} / {@code MOBILE-APP}）
     */
    private String deviceType;

    /**
     * 发起请求的客户端来源 IP（可空）
     */
    private String clientIp;
}
