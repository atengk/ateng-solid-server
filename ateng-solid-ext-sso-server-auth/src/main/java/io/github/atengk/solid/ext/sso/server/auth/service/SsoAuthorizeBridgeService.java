package io.github.atengk.solid.ext.sso.server.auth.service;

import cn.dev33.satoken.session.SaSession;
import cn.dev33.satoken.stp.StpLogic;
import io.github.atengk.boot.core.code.CommonResultCode;
import io.github.atengk.boot.core.exception.BusinessException;
import io.github.atengk.boot.oauth2.server.exception.OAuth2ProtocolException;
import io.github.atengk.boot.oauth2.server.exception.OAuth2ServerResultCode;
import io.github.atengk.boot.oauth2.server.model.OAuth2AuthorizationRequest;
import io.github.atengk.boot.oauth2.server.model.OAuth2AuthorizeResult;
import io.github.atengk.boot.oauth2.server.template.OAuth2ServerTemplate;
import io.github.atengk.boot.satoken.util.LoginHelper;
import io.github.atengk.solid.common.constant.SolidConstants;
import io.github.atengk.solid.common.properties.SolidTenantProperties;
import io.github.atengk.solid.ext.sso.server.api.dto.SsoClientRuntimeDTO;
import io.github.atengk.solid.ext.sso.server.api.result.ExtSsoServerResultCode;
import io.github.atengk.solid.ext.sso.server.auth.cache.SsoAuthRuntimeCache;
import io.github.atengk.solid.ext.sso.server.auth.request.SsoAuthorizeConfirmRequest;
import io.github.atengk.solid.ext.sso.server.auth.request.SsoAuthorizeInspectRequest;
import io.github.atengk.solid.ext.sso.server.auth.vo.SsoAuthorizeConfirmVO;
import io.github.atengk.solid.ext.sso.server.auth.vo.SsoAuthorizeInspectVO;
import io.github.atengk.solid.system.api.dto.OidcUserClaimsDTO;
import io.github.atengk.solid.system.api.service.RemoteUserService;
import lombok.RequiredArgsConstructor;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.util.CollectionUtils;
import org.springframework.util.StringUtils;

import java.time.Clock;
import java.time.Instant;
import java.util.Collections;
import java.util.List;

/**
 * SPA 两阶段授权同意桥接核心服务（强绑定真实 {@code ownerTenantId}，严禁采信 {@code X-Tenant-Id} 观察态头）。
 *
 * @author Ateng
 * @since 2026-12-15
 */
@RequiredArgsConstructor
public class SsoAuthorizeBridgeService {

    public static final String STATUS_REDIRECT = "REDIRECT";
    public static final String STATUS_CONSENT_REQUIRED = "CONSENT_REQUIRED";
    public static final String STATUS_REAUTH_REQUIRED = "REAUTH_REQUIRED";

    private final OAuth2ServerTemplate serverTemplate;
    private final SsoAuthRuntimeCache runtimeCache;
    private final ObjectProvider<RemoteUserService> remoteUserServiceProvider;
    private final ObjectProvider<SolidTenantProperties> tenantPropertiesProvider;
    private final ObjectProvider<Clock> clockProvider;

    /**
     * 探测并推进待决授权请求（{@code req1 -> req2} 或免同意直跳，刷新 {@code req2} 保持幂等且不误消费 {@code req1}）。
     *
     * @param request 探测请求参数
     * @return 推进决策与页面渲染摘要
     */
    public SsoAuthorizeInspectVO inspect(SsoAuthorizeInspectRequest request) {
        OwnerIdentity owner = requireAuthenticatedOwner();
        String authReqId = request.getAuthReqId().trim();

        // 1. 预检不消费待决授权请求并校验客户端与多租户准入矩阵
        OAuth2AuthorizationRequest authReq = peekAuthorizationRequest(authReqId);
        SsoClientRuntimeDTO client = requireClientAccessible(authReq.getClientId(), owner.ownerTenantId());
        OidcUserClaimsDTO userClaims = requireActiveUserClaims(owner.ownerTenantId(), owner.userId());

        // 2. 若已进入 req2（已绑定主体），校验一致性后幂等返回展示视图（不消费 req2）
        String ownerUserIdStr = String.valueOf(owner.userId());
        String ownerTenantIdStr = String.valueOf(owner.ownerTenantId());
        if (StringUtils.hasText(authReq.getSubjectId())) {
            if (!ownerUserIdStr.equals(authReq.getSubjectId())
                    || (StringUtils.hasText(authReq.getTenantId()) && !ownerTenantIdStr.equals(authReq.getTenantId()))) {
                throw new BusinessException(ExtSsoServerResultCode.AUTH_SUBJECT_MISMATCH);
            }
            return buildConsentRequiredVO(authReqId, authReq, client, userClaims);
        }

        // 3. 尚为 req1：在消费前先行判定 prompt=login 与 max_age，命中则原样保留 req1 返回 REAUTH_REQUIRED
        Instant authenticatedAt = resolveAuthenticatedAt();
        if (requiresFreshLogin(authReq, authenticatedAt)) {
            return SsoAuthorizeInspectVO.builder()
                    .status(STATUS_REAUTH_REQUIRED)
                    .authReqId(authReqId)
                    .build();
        }

        // 4. 原子推进 req1 -> 签发授权码或绑定主体后的 req2
        OAuth2AuthorizeResult resumed;
        try {
            resumed = serverTemplate.resumeAuthorization(authReqId);
        } catch (OAuth2ProtocolException ex) {
            if (OAuth2ServerResultCode.INTERACTION_REQUIRED.getCode().equals(ex.getCode())) {
                return SsoAuthorizeInspectVO.builder()
                        .status(STATUS_REAUTH_REQUIRED)
                        .authReqId(authReqId)
                        .build();
            }
            throw translateProtocolException(ex);
        }

        if (resumed.getStatus() == OAuth2AuthorizeResult.Status.AUTHORIZATION_CODE_ISSUED) {
            return SsoAuthorizeInspectVO.builder()
                    .status(STATUS_REDIRECT)
                    .redirectTo(resumed.getRedirectUri())
                    .build();
        }

        List<String> requestedScopes = CollectionUtils.isEmpty(resumed.getRequestedScopes())
                ? Collections.emptyList()
                : List.copyOf(resumed.getRequestedScopes());
        return SsoAuthorizeInspectVO.builder()
                .status(STATUS_CONSENT_REQUIRED)
                .authReqId(resumed.getAuthReqId())
                .clientId(client.getClientId())
                .clientName(client.getClientName())
                .logoUrl(client.getLogoUrl())
                .description(client.getDescription())
                .requestedScopes(requestedScopes)
                .rememberableScopes(client.isAutoApprove() ? Collections.emptyList() : requestedScopes)
                .tenantCode(userClaims.getTenantCode())
                .username(userClaims.getUsername())
                .build();
    }

    /**
     * 处理用户对绑定态 {@code req2} 的批准或拒绝决策，返回客户端回调地址。
     *
     * @param request 确认请求参数
     * @return 回调跳转视图
     */
    public SsoAuthorizeConfirmVO confirm(SsoAuthorizeConfirmRequest request) {
        OwnerIdentity owner = requireAuthenticatedOwner();
        String authReqId = request.getAuthReqId().trim();

        OAuth2AuthorizationRequest authReq = peekAuthorizationRequest(authReqId);
        requireClientAccessible(authReq.getClientId(), owner.ownerTenantId());
        requireActiveUserClaims(owner.ownerTenantId(), owner.userId());

        String ownerUserIdStr = String.valueOf(owner.userId());
        String ownerTenantIdStr = String.valueOf(owner.ownerTenantId());
        if (!StringUtils.hasText(authReq.getSubjectId())) {
            throw new BusinessException(ExtSsoServerResultCode.AUTH_REQUEST_INVALID, "授权请求尚未完成主体绑定，请先调用 inspect");
        }
        if (!ownerUserIdStr.equals(authReq.getSubjectId())
                || (StringUtils.hasText(authReq.getTenantId()) && !ownerTenantIdStr.equals(authReq.getTenantId()))) {
            throw new BusinessException(ExtSsoServerResultCode.AUTH_SUBJECT_MISMATCH);
        }

        try {
            OAuth2AuthorizeResult result = Boolean.TRUE.equals(request.getApproved())
                    ? serverTemplate.approveAuthorization(authReqId, request.getApprovedScopes())
                    : serverTemplate.denyAuthorization(authReqId, "access_denied");
            return SsoAuthorizeConfirmVO.builder()
                    .status(STATUS_REDIRECT)
                    .redirectTo(result.getRedirectUri())
                    .build();
        } catch (OAuth2ProtocolException ex) {
            throw translateProtocolException(ex);
        }
    }

    private OAuth2AuthorizationRequest peekAuthorizationRequest(String authReqId) {
        try {
            return serverTemplate.getAuthorizationRequest(authReqId);
        } catch (OAuth2ProtocolException ex) {
            throw translateProtocolException(ex);
        }
    }

    private SsoClientRuntimeDTO requireClientAccessible(String clientId, Long ownerTenantId) {
        SsoClientRuntimeDTO client = runtimeCache.getClient(clientId);
        if (client == null) {
            throw new BusinessException(ExtSsoServerResultCode.CLIENT_NOT_FOUND);
        }
        if (!client.isEnabled()) {
            throw new BusinessException(ExtSsoServerResultCode.CLIENT_DISABLED);
        }
        boolean sameTenant = ownerTenantId.equals(client.getTenantId());
        boolean crossTenantAllowed = SolidConstants.PLATFORM_TENANT_ID.equals(client.getTenantId())
                && client.isAllowCrossTenant();
        if (!sameTenant && !crossTenantAllowed) {
            throw new BusinessException(ExtSsoServerResultCode.AUTH_CLIENT_TENANT_DENIED);
        }
        return client;
    }

    private OidcUserClaimsDTO requireActiveUserClaims(Long ownerTenantId, Long userId) {
        RemoteUserService remoteUserService = remoteUserServiceProvider.getIfAvailable();
        if (remoteUserService == null) {
            throw new BusinessException(CommonResultCode.SERVICE_UNAVAILABLE, "系统用户服务未就绪");
        }
        OidcUserClaimsDTO claims = remoteUserService.getOidcUserClaims(ownerTenantId, userId, false, false);
        if (claims == null || !claims.isTenantAvailable() || !claims.isUserEnabled()) {
            throw new BusinessException(ExtSsoServerResultCode.AUTH_CLIENT_TENANT_DENIED, "当前账号或归属租户已停用或过期");
        }
        return claims;
    }

    private boolean requiresFreshLogin(OAuth2AuthorizationRequest authReq, Instant authenticatedAt) {
        boolean hasPromptLogin = !CollectionUtils.isEmpty(authReq.getPrompts())
                && authReq.getPrompts().contains("login");
        if (hasPromptLogin) {
            Instant createdAt = authReq.getCreatedAt();
            if (authenticatedAt == null || (createdAt != null && !authenticatedAt.isAfter(createdAt))) {
                return true;
            }
        }
        Long maxAge = authReq.getMaxAge();
        if (maxAge != null) {
            if (maxAge == 0L || authenticatedAt == null) {
                return true;
            }
            Instant now = clockProvider.getIfAvailable(Clock::systemUTC).instant();
            return now.isAfter(authenticatedAt.plusSeconds(maxAge));
        }
        return false;
    }

    private SsoAuthorizeInspectVO buildConsentRequiredVO(
            String authReqId,
            OAuth2AuthorizationRequest authReq,
            SsoClientRuntimeDTO client,
            OidcUserClaimsDTO userClaims
    ) {
        List<String> requestedScopes = CollectionUtils.isEmpty(authReq.getRequestedScopes())
                ? Collections.emptyList()
                : List.copyOf(authReq.getRequestedScopes());
        return SsoAuthorizeInspectVO.builder()
                .status(STATUS_CONSENT_REQUIRED)
                .authReqId(authReqId)
                .clientId(client.getClientId())
                .clientName(client.getClientName())
                .logoUrl(client.getLogoUrl())
                .description(client.getDescription())
                .requestedScopes(requestedScopes)
                .rememberableScopes(client.isAutoApprove() ? Collections.emptyList() : requestedScopes)
                .tenantCode(userClaims.getTenantCode())
                .username(userClaims.getUsername())
                .build();
    }

    private OwnerIdentity requireAuthenticatedOwner() {
        if (!LoginHelper.isLogin(SolidConstants.ADMIN_LOGIN_TYPE)) {
            throw new BusinessException(CommonResultCode.UNAUTHORIZED, "未登录或会话已失效");
        }
        Long userId = LoginHelper.getUserIdAsLong(SolidConstants.ADMIN_LOGIN_TYPE);
        if (userId == null || userId <= 0L) {
            throw new BusinessException(CommonResultCode.UNAUTHORIZED, "未识别当前登录用户");
        }
        String rawTenantId = LoginHelper.getTenantId(SolidConstants.ADMIN_LOGIN_TYPE);
        Long ownerTenantId;
        if (!StringUtils.hasText(rawTenantId)) {
            SolidTenantProperties tenantProps = tenantPropertiesProvider.getIfAvailable();
            if (tenantProps == null || !tenantProps.isEnabled()) {
                ownerTenantId = SolidConstants.PLATFORM_TENANT_ID;
            } else {
                throw new BusinessException(CommonResultCode.UNAUTHORIZED, "会话归属租户上下文无效");
            }
        } else {
            try {
                ownerTenantId = Long.parseLong(rawTenantId.trim());
            } catch (NumberFormatException ex) {
                throw new BusinessException(CommonResultCode.UNAUTHORIZED, "会话归属租户标识格式无效", ex);
            }
        }
        return new OwnerIdentity(ownerTenantId, userId);
    }

    private static Instant resolveAuthenticatedAt() {
        try {
            StpLogic logic = LoginHelper.getStpLogic(SolidConstants.ADMIN_LOGIN_TYPE);
            String tokenValue = logic.getTokenValue();
            if (StringUtils.hasText(tokenValue)) {
                SaSession tokenSession = logic.getTokenSessionByToken(tokenValue, false);
                if (tokenSession != null && tokenSession.getCreateTime() > 0) {
                    return Instant.ofEpochMilli(tokenSession.getCreateTime());
                }
            }
            SaSession accountSession = logic.getSession(false);
            if (accountSession != null && accountSession.getCreateTime() > 0) {
                return Instant.ofEpochMilli(accountSession.getCreateTime());
            }
        } catch (RuntimeException ignored) {
            // 无法解析会话时间戳时返回 null 交由上层策略保守处理
        }
        return null;
    }

    private static BusinessException translateProtocolException(OAuth2ProtocolException ex) {
        Integer code = ex.getCode();
        if (OAuth2ServerResultCode.INVALID_SCOPE.getCode().equals(code)) {
            return new BusinessException(ExtSsoServerResultCode.AUTH_SCOPE_INVALID, ex.getErrorDescription(), ex);
        }
        if (OAuth2ServerResultCode.INVALID_CLIENT.getCode().equals(code)) {
            return new BusinessException(ExtSsoServerResultCode.CLIENT_NOT_FOUND, ex.getErrorDescription(), ex);
        }
        if (OAuth2ServerResultCode.INTERACTION_REQUIRED.getCode().equals(code)) {
            return new BusinessException(ExtSsoServerResultCode.AUTH_REAUTH_REQUIRED, ex.getErrorDescription(), ex);
        }
        if (ex.getErrorDescription() != null && ex.getErrorDescription().contains("主体不一致")) {
            return new BusinessException(ExtSsoServerResultCode.AUTH_SUBJECT_MISMATCH, ex.getErrorDescription(), ex);
        }
        return new BusinessException(ExtSsoServerResultCode.AUTH_REQUEST_INVALID, ex.getErrorDescription(), ex);
    }

    private record OwnerIdentity(Long ownerTenantId, Long userId) {
    }
}
