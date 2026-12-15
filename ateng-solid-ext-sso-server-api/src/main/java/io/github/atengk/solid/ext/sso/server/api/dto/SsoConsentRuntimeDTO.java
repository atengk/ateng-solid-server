package io.github.atengk.solid.ext.sso.server.api.dto;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.io.Serial;
import java.io.Serializable;
import java.time.LocalDateTime;
import java.util.Collections;
import java.util.List;

/**
 * 用户对指定 OAuth2/OIDC 客户端的已授权 Scope 运行时 DTO（强绑定 {@code ownerTenantId}）。
 *
 * @author Ateng
 * @since 2026-12-15
 */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class SsoConsentRuntimeDTO implements Serializable {

    @Serial
    private static final long serialVersionUID = 1L;

    private Long id;
    private Long tenantId;
    private Long userId;
    private String clientId;

    @Builder.Default
    private List<String> grantedScopes = Collections.emptyList();

    private LocalDateTime grantedTime;
}
