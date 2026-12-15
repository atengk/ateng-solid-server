package io.github.atengk.solid.ext.sso.server.storage.request;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.Size;
import lombok.Data;

import java.util.List;

/**
 * 新增 OAuth 2.0 / OIDC 客户端应用请求参数。
 *
 * @author Ateng
 * @since 2026-12-15
 */
@Data
public class SsoClientCreateRequest {

    /**
     * 可选自定义客户端标识（留空自动生成 {@code ssocli_} 前缀标识）
     */
    @Size(max = 64, message = "clientId 长度不能超过 64 字符")
    private String clientId;

    /**
     * 客户端展示名称
     */
    @NotBlank(message = "clientName 不能为空")
    @Size(max = 120, message = "clientName 长度不能超过 120 字符")
    private String clientName;

    /**
     * 客户端类型（{@code CONFIDENTIAL} / {@code PUBLIC}）
     */
    @NotBlank(message = "clientType 不能为空")
    private String clientType;

    /**
     * 允许的令牌端点认证方式
     */
    private List<String> tokenEndpointAuthMethods;

    /**
     * 允许的授权模式列表
     */
    @NotEmpty(message = "authorizedGrantTypes 不能为空")
    private List<String> authorizedGrantTypes;

    /**
     * 精确回调 URI 列表（上限 20 条）
     */
    @NotEmpty(message = "redirectUris 不能为空")
    private List<String> redirectUris;

    /**
     * 精确登出回调 URI 列表（上限 20 条）
     */
    private List<String> postLogoutRedirectUris;

    /**
     * 规范化 CORS Origin 列表（上限 20 条）
     */
    private List<String> allowedOrigins;

    /**
     * 允许请求的 Scope 列表（上限 30 项）
     */
    @NotEmpty(message = "allowedScopes 不能为空")
    private List<String> allowedScopes;

    /**
     * 是否强制 PKCE S256（{@code PUBLIC} 强锁 {@code true}）
     */
    private Boolean requirePkce;

    /**
     * 是否免确认直接自动批准
     */
    private Boolean autoApprove;

    /**
     * 是否允许跨租户登录（仅平台默认租户 {@code 0} 可开启）
     */
    private Boolean allowCrossTenant;

    /**
     * Access Token 覆写有效期（秒，60~86400）
     */
    private Integer accessTokenTtlSeconds;

    /**
     * ID Token 覆写有效期（秒，60~86400）
     */
    private Integer idTokenTtlSeconds;

    /**
     * Refresh Token 覆写有效期（秒，300~7776000）
     */
    private Integer refreshTokenTtlSeconds;

    /**
     * 同意页可选图标地址
     */
    @Size(max = 512, message = "logoUrl 长度不能超过 512 字符")
    private String logoUrl;

    /**
     * 应用简介
     */
    @Size(max = 512, message = "description 长度不能超过 512 字符")
    private String description;
}
