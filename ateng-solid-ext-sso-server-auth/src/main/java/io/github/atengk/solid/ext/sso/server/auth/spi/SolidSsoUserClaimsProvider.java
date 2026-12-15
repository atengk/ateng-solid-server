package io.github.atengk.solid.ext.sso.server.auth.spi;

import io.github.atengk.boot.oauth2.server.exception.OAuth2ProtocolException;
import io.github.atengk.boot.oauth2.server.model.OAuth2UserClaims;
import io.github.atengk.boot.oauth2.server.spi.OAuth2TokenStore;
import io.github.atengk.boot.oauth2.server.spi.OAuth2UserClaimsProvider;
import io.github.atengk.solid.system.api.dto.OidcUserClaimsDTO;
import io.github.atengk.solid.system.api.service.RemoteUserService;
import lombok.RequiredArgsConstructor;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.util.CollectionUtils;
import org.springframework.util.StringUtils;

import java.time.Clock;
import java.time.ZoneId;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Set;

/**
 * 方案 A 标准 4 Scope 声明裁剪与运行期 Fail-Closed 实时可用态复核 {@link OAuth2UserClaimsProvider} 实现。
 * <p>
 * 仅在已授权 {@code email}/{@code phone} Scope 时向系统域请求按需解密联系字段，绝不虚标 {@code *_verified=true}；
 * 一旦发现账号或归属租户已停用/删除，立即吊销对应全部活跃令牌家族并拒绝签发。
 * </p>
 *
 * @author Ateng
 * @since 2026-12-15
 */
@RequiredArgsConstructor
public class SolidSsoUserClaimsProvider implements OAuth2UserClaimsProvider {

    private static final String SCOPE_PROFILE = "profile";
    private static final String SCOPE_EMAIL = "email";
    private static final String SCOPE_PHONE = "phone";

    private final ObjectProvider<RemoteUserService> remoteUserServiceProvider;
    private final ObjectProvider<OAuth2TokenStore> tokenStoreProvider;
    private final ObjectProvider<Clock> clockProvider;

    @Override
    public OAuth2UserClaims loadUserClaims(
            String subjectId,
            String tenantId,
            Set<String> grantedScopes,
            String clientId
    ) {
        Long userId = parseLongOrNull(subjectId);
        Long ownerTenantId = parseLongOrNull(tenantId);
        if (userId == null || ownerTenantId == null) {
            revokeSubjectFamiliesQuietly(subjectId, tenantId);
            throw OAuth2ProtocolException.invalidAccessToken("授权主体或归属租户上下文无效");
        }
        RemoteUserService remoteUserService = remoteUserServiceProvider.getIfAvailable();
        if (remoteUserService == null) {
            throw OAuth2ProtocolException.invalidAccessToken("系统用户声明服务暂不可用");
        }

        boolean includeProfile = !CollectionUtils.isEmpty(grantedScopes) && grantedScopes.contains(SCOPE_PROFILE);
        boolean includeEmail = !CollectionUtils.isEmpty(grantedScopes) && grantedScopes.contains(SCOPE_EMAIL);
        boolean includePhone = !CollectionUtils.isEmpty(grantedScopes) && grantedScopes.contains(SCOPE_PHONE);

        OidcUserClaimsDTO dto = remoteUserService.getOidcUserClaims(ownerTenantId, userId, includeEmail, includePhone);
        if (dto == null || !dto.isTenantAvailable() || !dto.isUserEnabled()) {
            revokeSubjectFamiliesQuietly(subjectId, tenantId);
            throw OAuth2ProtocolException.invalidAccessToken("账号或归属租户已停用或不存在，授权令牌已吊销");
        }

        Map<String, Object> additionalClaims = new LinkedHashMap<>(2);
        additionalClaims.put("tenant_id", String.valueOf(ownerTenantId));
        if (StringUtils.hasText(dto.getTenantCode())) {
            additionalClaims.put("tenant_code", dto.getTenantCode());
        }

        OAuth2UserClaims.Builder builder = OAuth2UserClaims.builder()
                .subjectId(String.valueOf(userId))
                .additionalClaims(additionalClaims);

        if (includeProfile) {
            String displayName = StringUtils.hasText(dto.getNickname()) ? dto.getNickname() : dto.getUsername();
            builder.preferredUsername(dto.getUsername())
                    .nickname(dto.getNickname())
                    .name(displayName)
                    .picture(dto.getAvatarUrl())
                    .gender(dto.getGender());
            if (dto.getUpdateTime() != null) {
                builder.updatedAtEpochSeconds(
                        dto.getUpdateTime().atZone(ZoneId.systemDefault()).toEpochSecond());
            }
        }
        if (includeEmail && StringUtils.hasText(dto.getEmail())) {
            // 不虚标 email_verified=true
            builder.email(dto.getEmail());
        }
        if (includePhone && StringUtils.hasText(dto.getPhone())) {
            // 不虚标 phone_number_verified=true
            builder.phoneNumber(dto.getPhone());
        }
        return builder.build();
    }

    private void revokeSubjectFamiliesQuietly(String subjectId, String tenantId) {
        if (!StringUtils.hasText(subjectId)) {
            return;
        }
        OAuth2TokenStore tokenStore = tokenStoreProvider.getIfAvailable();
        if (tokenStore == null) {
            return;
        }
        Clock clock = clockProvider.getIfAvailable(Clock::systemUTC);
        tokenStore.revokeTokenFamiliesBySubject(subjectId.trim(), tenantId, null, clock.instant());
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
