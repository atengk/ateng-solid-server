package io.github.atengk.solid.ext.sso.server.auth.spi;

import io.github.atengk.boot.oauth2.server.model.OAuth2ConsentRecord;
import io.github.atengk.boot.oauth2.server.spi.OAuth2ConsentStore;
import io.github.atengk.solid.ext.sso.server.api.dto.SsoConsentRuntimeDTO;
import io.github.atengk.solid.ext.sso.server.auth.cache.SsoAuthRuntimeCache;
import lombok.RequiredArgsConstructor;
import org.springframework.util.CollectionUtils;
import org.springframework.util.StringUtils;

import java.time.Instant;
import java.time.ZoneId;
import java.util.List;

/**
 * 基于零私钥运行时契约的 {@link OAuth2ConsentStore} 适配器（增量授权统一走服务端并集合并）。
 *
 * @author Ateng
 * @since 2026-12-15
 */
@RequiredArgsConstructor
public class SolidSsoConsentStore implements OAuth2ConsentStore {

    private final SsoAuthRuntimeCache runtimeCache;

    @Override
    public void saveConsent(OAuth2ConsentRecord record) {
        if (record == null || CollectionUtils.isEmpty(record.getGrantedScopes())) {
            return;
        }
        Long tenantId = parseLongOrNull(record.getTenantId());
        Long userId = parseLongOrNull(record.getSubjectId());
        if (tenantId == null || userId == null || !StringUtils.hasText(record.getClientId())) {
            return;
        }
        runtimeCache.requireRuntimeService().saveMergedConsent(
                tenantId, userId, record.getClientId().trim(), List.copyOf(record.getGrantedScopes()));
    }

    @Override
    public OAuth2ConsentRecord findConsent(String subjectId, String tenantId, String clientId) {
        Long ownerTenantId = parseLongOrNull(tenantId);
        Long userId = parseLongOrNull(subjectId);
        if (ownerTenantId == null || userId == null || !StringUtils.hasText(clientId)) {
            return null;
        }
        SsoConsentRuntimeDTO dto = runtimeCache.requireRuntimeService()
                .findConsent(ownerTenantId, userId, clientId.trim());
        if (dto == null || CollectionUtils.isEmpty(dto.getGrantedScopes())) {
            return null;
        }
        Instant grantedAt = dto.getGrantedTime() != null
                ? dto.getGrantedTime().atZone(ZoneId.systemDefault()).toInstant()
                : null;
        return OAuth2ConsentRecord.builder()
                .subjectId(String.valueOf(dto.getUserId()))
                .tenantId(String.valueOf(dto.getTenantId()))
                .clientId(dto.getClientId())
                .grantedScopes(dto.getGrantedScopes())
                .grantedAt(grantedAt)
                .build();
    }

    @Override
    public void revokeConsent(String subjectId, String tenantId, String clientId) {
        Long ownerTenantId = parseLongOrNull(tenantId);
        Long userId = parseLongOrNull(subjectId);
        if (ownerTenantId == null || userId == null || !StringUtils.hasText(clientId)) {
            return;
        }
        runtimeCache.requireRuntimeService().revokeConsent(ownerTenantId, userId, clientId.trim());
    }

    private static Long parseLongOrNull(String raw) {
        if (!StringUtils.hasText(raw)) {
            return null;
        }
        try {
            return Long.parseLong(raw.trim());
        } catch (NumberFormatException ex) {
            return null;
        }
    }
}
