package io.github.atengk.solid.ext.sso.server.api.dto;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.io.Serial;
import java.io.Serializable;
import java.util.Collections;
import java.util.List;

/**
 * 零密钥客户端公开运行时元数据 DTO，严禁包含任何客户端密钥哈希或掩码字段。
 *
 * @author Ateng
 * @since 2026-12-15
 */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class SsoClientRuntimeDTO implements Serializable {

    @Serial
    private static final long serialVersionUID = 1L;

    private Long id;
    private Long tenantId;
    private String clientId;
    private String clientName;
    private String clientType;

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

    private boolean requirePkce;
    private boolean autoApprove;
    private boolean allowCrossTenant;
    private Integer accessTokenTtlSeconds;
    private Integer idTokenTtlSeconds;
    private Integer refreshTokenTtlSeconds;
    private boolean enabled;
    private String logoUrl;
    private String description;
}
