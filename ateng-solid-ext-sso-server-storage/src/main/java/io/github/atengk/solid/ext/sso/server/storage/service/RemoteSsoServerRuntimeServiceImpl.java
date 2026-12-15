package io.github.atengk.solid.ext.sso.server.storage.service;

import io.github.atengk.solid.ext.sso.server.api.dto.SsoClientRuntimeDTO;
import io.github.atengk.solid.ext.sso.server.api.dto.SsoConsentRuntimeDTO;
import io.github.atengk.solid.ext.sso.server.api.dto.SsoJwkPublicDTO;
import io.github.atengk.solid.ext.sso.server.api.service.RemoteSsoServerRuntimeService;
import lombok.RequiredArgsConstructor;

import java.util.List;
import java.util.Map;

/**
 * {@link RemoteSsoServerRuntimeService} 零私钥存储侧默认实现，统一收口委派至客户端、JWK 与授权同意服务。
 *
 * @author Ateng
 * @since 2026-12-15
 */
@RequiredArgsConstructor
public class RemoteSsoServerRuntimeServiceImpl implements RemoteSsoServerRuntimeService {

    private final SsoClientService ssoClientService;
    private final SsoCorsOriginsProjector corsOriginsProjector;
    private final SsoJwkKeyService ssoJwkKeyService;
    private final SsoGrantService ssoGrantService;

    @Override
    public SsoClientRuntimeDTO getClientByClientId(String clientId) {
        return ssoClientService.getClientByClientId(clientId);
    }

    @Override
    public boolean verifyClientSecret(String clientId, String rawSecret) {
        return ssoClientService.verifyClientSecret(clientId, rawSecret);
    }

    @Override
    public List<String> listAllEnabledAllowedOrigins() {
        return corsOriginsProjector.listAllEnabledAllowedOrigins();
    }

    @Override
    public List<SsoJwkPublicDTO> listVerificationPublicJwks() {
        return ssoJwkKeyService.listVerificationPublicJwks();
    }

    @Override
    public String getActiveKeyId() {
        return ssoJwkKeyService.getActiveKeyId();
    }

    @Override
    public String signIdTokenJws(Map<String, Object> header, Map<String, Object> claims) {
        return ssoJwkKeyService.signIdTokenJws(header, claims);
    }

    @Override
    public SsoConsentRuntimeDTO findConsent(Long ownerTenantId, Long userId, String clientId) {
        return ssoGrantService.findConsent(ownerTenantId, userId, clientId);
    }

    @Override
    public void saveMergedConsent(Long ownerTenantId, Long userId, String clientId, List<String> approvedScopes) {
        ssoGrantService.saveMergedConsent(ownerTenantId, userId, clientId, approvedScopes);
    }

    @Override
    public void revokeConsent(Long ownerTenantId, Long userId, String clientId) {
        ssoGrantService.revokeConsent(ownerTenantId, userId, clientId);
    }
}
