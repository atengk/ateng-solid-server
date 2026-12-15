package io.github.atengk.solid.ext.sso.server.auth.spi;

import io.github.atengk.boot.oauth2.server.enums.OAuth2ClientAuthMethod;
import io.github.atengk.boot.oauth2.server.enums.OAuth2ClientType;
import io.github.atengk.boot.oauth2.server.enums.OAuth2GrantType;
import io.github.atengk.boot.oauth2.server.model.OAuth2Client;
import io.github.atengk.boot.oauth2.server.spi.OAuth2ClientLoader;
import io.github.atengk.solid.ext.sso.server.api.dto.SsoClientRuntimeDTO;
import io.github.atengk.solid.ext.sso.server.auth.cache.SsoAuthRuntimeCache;
import lombok.RequiredArgsConstructor;
import org.springframework.util.CollectionUtils;
import org.springframework.util.StringUtils;

import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/**
 * 基于零私钥运行时契约的 {@link OAuth2ClientLoader} 适配器。
 * <p>
 * 公开元数据经本地短缓存加载，客户端密钥核验全程委托 {@code ext-sso-server-storage} 在其进程内恒定时间完成。
 * </p>
 *
 * @author Ateng
 * @since 2026-12-15
 */
@RequiredArgsConstructor
public class SolidSsoClientLoader implements OAuth2ClientLoader {

    /**
     * 挂载于 {@link OAuth2Client#getMetadata()} 的跨租户许可元数据键
     */
    public static final String META_ALLOW_CROSS_TENANT = "allowCrossTenant";

    private final SsoAuthRuntimeCache runtimeCache;

    @Override
    public OAuth2Client loadByClientId(String clientId) {
        SsoClientRuntimeDTO dto = runtimeCache.getClient(clientId);
        if (dto == null || !dto.isEnabled()) {
            return null;
        }
        return toOAuth2Client(dto);
    }

    @Override
    public boolean verifyClientSecret(String clientId, String rawSecret) {
        if (!StringUtils.hasText(clientId) || !StringUtils.hasText(rawSecret)) {
            return false;
        }
        return runtimeCache.requireRuntimeService().verifyClientSecret(clientId.trim(), rawSecret);
    }

    private static OAuth2Client toOAuth2Client(SsoClientRuntimeDTO dto) {
        OAuth2ClientType clientType = OAuth2ClientType.fromCode(dto.getClientType());
        if (clientType == null) {
            clientType = OAuth2ClientType.CONFIDENTIAL;
        }
        List<OAuth2ClientAuthMethod> authMethods = new ArrayList<>();
        if (!CollectionUtils.isEmpty(dto.getTokenEndpointAuthMethods())) {
            for (String code : dto.getTokenEndpointAuthMethods()) {
                OAuth2ClientAuthMethod method = OAuth2ClientAuthMethod.fromCode(code);
                if (method != null) {
                    authMethods.add(method);
                }
            }
        }
        List<OAuth2GrantType> grantTypes = new ArrayList<>();
        if (!CollectionUtils.isEmpty(dto.getAuthorizedGrantTypes())) {
            for (String code : dto.getAuthorizedGrantTypes()) {
                OAuth2GrantType grantType = OAuth2GrantType.fromCode(code);
                if (grantType != null) {
                    grantTypes.add(grantType);
                }
            }
        }
        OAuth2Client.Builder builder = OAuth2Client.builder()
                .clientId(dto.getClientId())
                .clientName(dto.getClientName())
                .clientType(clientType)
                .tokenEndpointAuthMethods(authMethods)
                .authorizedGrantTypes(grantTypes)
                .redirectUris(dto.getRedirectUris())
                .postLogoutRedirectUris(dto.getPostLogoutRedirectUris())
                .allowedScopes(dto.getAllowedScopes())
                .requirePkce(dto.isRequirePkce())
                .autoApprove(dto.isAutoApprove())
                .tenantId(dto.getTenantId() != null ? String.valueOf(dto.getTenantId()) : null)
                .metadata(Map.of(META_ALLOW_CROSS_TENANT, dto.isAllowCrossTenant()));
        if (dto.getAccessTokenTtlSeconds() != null && dto.getAccessTokenTtlSeconds() > 0) {
            builder.accessTokenTtl(Duration.ofSeconds(dto.getAccessTokenTtlSeconds()));
        }
        if (dto.getIdTokenTtlSeconds() != null && dto.getIdTokenTtlSeconds() > 0) {
            builder.idTokenTtl(Duration.ofSeconds(dto.getIdTokenTtlSeconds()));
        }
        if (dto.getRefreshTokenTtlSeconds() != null && dto.getRefreshTokenTtlSeconds() > 0) {
            builder.refreshTokenTtl(Duration.ofSeconds(dto.getRefreshTokenTtlSeconds()));
        }
        return builder.build();
    }
}
