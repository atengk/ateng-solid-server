package io.github.atengk.solid.ext.sso.server.storage.vo;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.time.LocalDateTime;
import java.util.Collections;
import java.util.List;

/**
 * 统一身份源客户端安全视图对象（仅暴露脱敏掩码，绝不含密钥哈希或明文）。
 *
 * @author Ateng
 * @since 2026-12-15
 */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class SsoClientVO {

    private Long id;
    private Long tenantId;
    private String clientId;
    private String clientName;
    private String clientType;
    private String secretMask;
    private String secondarySecretMask;
    private LocalDateTime secondarySecretExpireTime;

    @Builder.Default
    private List<String> tokenEndpointAuthMethods = Collections.emptyList();

    @Builder.Default
    private List<String> authorizedGrantTypes = Collections.emptyList();

    @Builder.Default
    private List<String> redirectUris = Collections.emptyList();

    @Builder.Default
    private List<String> postLogoutRedirectUris = Collections.emptyList();

    @Builder.Default
    private List<String> allowedOrigins = Collections.emptyList();

    @Builder.Default
    private List<String> allowedScopes = Collections.emptyList();

    private Boolean requirePkce;
    private Boolean autoApprove;
    private Boolean allowCrossTenant;
    private Integer accessTokenTtlSeconds;
    private Integer idTokenTtlSeconds;
    private Integer refreshTokenTtlSeconds;
    private Integer status;
    private String logoUrl;
    private String description;
    private Integer version;
    private LocalDateTime createTime;
    private LocalDateTime updateTime;
}
