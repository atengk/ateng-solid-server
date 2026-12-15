package io.github.atengk.solid.ext.sso.server.storage.entity;

import com.baomidou.mybatisplus.annotation.TableName;
import io.github.atengk.boot.mybatisplus.entity.BaseFullEntity;
import io.github.atengk.boot.mybatisplus.entity.TenantAware;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;
import lombok.ToString;

import java.io.Serial;
import java.time.LocalDateTime;

/**
 * 企业统一身份源 OAuth 2.0 / OIDC 1.0 Core 客户端应用持久层实体，映射 {@code ext_sso_client} 表。
 *
 * @author Ateng
 * @since 2026-12-15
 */
@Getter
@Setter
@NoArgsConstructor
@ToString(callSuper = true, exclude = {"clientSecretHash", "secondarySecretHash"})
@TableName("ext_sso_client")
public class ExtSsoClient extends BaseFullEntity implements TenantAware<Long> {

    @Serial
    private static final long serialVersionUID = 1L;

    /**
     * 归属租户主键（0 为平台默认租户）
     */
    private Long tenantId;

    /**
     * 全局唯一客户端标识（创建后锁定只读）
     */
    private String clientId;

    /**
     * 客户端展示名称
     */
    private String clientName;

    /**
     * 客户端类型（{@code CONFIDENTIAL} / {@code PUBLIC}）
     */
    private String clientType;

    /**
     * 主密钥 PBKDF2-HMAC-SHA256 慢哈希（严禁对外透出）
     */
    private String clientSecretHash;

    /**
     * 主密钥脱敏掩码（如 {@code ssosec_ab****xy}）
     */
    private String secretMask;

    /**
     * 宽限期内副密钥 PBKDF2-HMAC-SHA256 慢哈希（严禁对外透出）
     */
    private String secondarySecretHash;

    /**
     * 副密钥脱敏掩码
     */
    private String secondarySecretMask;

    /**
     * 副密钥宽限过期时刻
     */
    private LocalDateTime secondarySecretExpireTime;

    /**
     * 允许的令牌端点认证方式 JSON 数组
     */
    private String tokenEndpointAuthMethodsJson;

    /**
     * 允许的授权模式 JSON 数组
     */
    private String authorizedGrantTypesJson;

    /**
     * 精确回调 URI JSON 数组
     */
    private String redirectUrisJson;

    /**
     * 精确登出回调 URI JSON 数组
     */
    private String postLogoutRedirectUrisJson;

    /**
     * 规范化 CORS Origin JSON 数组
     */
    private String allowedOriginsJson;

    /**
     * 允许 Scope JSON 数组
     */
    private String allowedScopesJson;

    /**
     * 是否强制 PKCE S256（0=否，1=是）
     */
    private Integer requirePkce;

    /**
     * 是否跳过授权同意页（0=否，1=是）
     */
    private Integer autoApprove;

    /**
     * 是否允许跨租户登录（0=否，1=是；仅平台租户 0 可开启）
     */
    private Integer allowCrossTenant;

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
     * 启停状态（0=正常，1=停用）
     */
    private Integer status;

    /**
     * 同意页可选图标地址
     */
    private String logoUrl;

    /**
     * 应用简介
     */
    private String description;
}
