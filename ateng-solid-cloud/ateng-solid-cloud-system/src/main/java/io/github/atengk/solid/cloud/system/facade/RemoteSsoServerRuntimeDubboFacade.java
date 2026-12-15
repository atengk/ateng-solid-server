package io.github.atengk.solid.cloud.system.facade;

import io.github.atengk.boot.core.code.CommonResultCode;
import io.github.atengk.boot.core.exception.BusinessException;
import io.github.atengk.solid.ext.sso.server.api.dto.SsoClientRuntimeDTO;
import io.github.atengk.solid.ext.sso.server.api.dto.SsoConsentRuntimeDTO;
import io.github.atengk.solid.ext.sso.server.api.dto.SsoJwkPublicDTO;
import io.github.atengk.solid.ext.sso.server.api.service.RemoteSsoServerRuntimeService;
import lombok.RequiredArgsConstructor;
import org.apache.dubbo.config.annotation.DubboService;
import org.springframework.beans.factory.ObjectProvider;

import java.util.List;
import java.util.Map;

/**
 * 统一身份源零私钥运行时远程服务 Dubbo 3 Triple 薄门面，1:1 委托至可选的 {@link RemoteSsoServerRuntimeService} 持久化实现；
 * 当扩展未启用导致本地未装配存储实现时保持可正常启动，并在跨壳误调用时 Fail-Closed 抛出 {@code 503}。
 *
 * @author Ateng
 * @since 2026-12-15
 */
@DubboService
@RequiredArgsConstructor
public class RemoteSsoServerRuntimeDubboFacade implements RemoteSsoServerRuntimeService {

    private final ObjectProvider<RemoteSsoServerRuntimeService> delegateProvider;

    @Override
    public SsoClientRuntimeDTO getClientByClientId(String clientId) {
        return requireDelegate().getClientByClientId(clientId);
    }

    @Override
    public boolean verifyClientSecret(String clientId, String rawSecret) {
        return requireDelegate().verifyClientSecret(clientId, rawSecret);
    }

    @Override
    public List<String> listAllEnabledAllowedOrigins() {
        return requireDelegate().listAllEnabledAllowedOrigins();
    }

    @Override
    public List<SsoJwkPublicDTO> listVerificationPublicJwks() {
        return requireDelegate().listVerificationPublicJwks();
    }

    @Override
    public String getActiveKeyId() {
        return requireDelegate().getActiveKeyId();
    }

    @Override
    public String signIdTokenJws(Map<String, Object> header, Map<String, Object> claims) {
        return requireDelegate().signIdTokenJws(header, claims);
    }

    @Override
    public SsoConsentRuntimeDTO findConsent(Long ownerTenantId, Long userId, String clientId) {
        return requireDelegate().findConsent(ownerTenantId, userId, clientId);
    }

    @Override
    public void saveMergedConsent(Long ownerTenantId, Long userId, String clientId, List<String> approvedScopes) {
        requireDelegate().saveMergedConsent(ownerTenantId, userId, clientId, approvedScopes);
    }

    @Override
    public void revokeConsent(Long ownerTenantId, Long userId, String clientId) {
        requireDelegate().revokeConsent(ownerTenantId, userId, clientId);
    }

    private RemoteSsoServerRuntimeService requireDelegate() {
        RemoteSsoServerRuntimeService delegate = delegateProvider.orderedStream()
                .filter(candidate -> candidate != this && !(candidate instanceof RemoteSsoServerRuntimeDubboFacade))
                .findFirst()
                .orElse(null);
        if (delegate == null) {
            throw new BusinessException(
                    CommonResultCode.SERVICE_UNAVAILABLE,
                    "统一身份源服务未启用或跨服务配置不一致"
            );
        }
        return delegate;
    }
}
