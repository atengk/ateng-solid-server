package io.github.atengk.solid.ext.sso.server.auth.spi;

import cn.dev33.satoken.session.SaSession;
import cn.dev33.satoken.stp.StpLogic;
import io.github.atengk.boot.oauth2.server.model.OAuth2AuthenticatedSubject;
import io.github.atengk.boot.oauth2.server.properties.OAuth2ServerProperties;
import io.github.atengk.boot.oauth2.server.spi.OAuth2SubjectResolver;
import io.github.atengk.boot.satoken.util.LoginHelper;
import io.github.atengk.solid.common.constant.SolidConstants;
import io.github.atengk.solid.common.properties.SolidTenantProperties;
import jakarta.servlet.http.HttpServletRequest;
import lombok.RequiredArgsConstructor;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.util.StringUtils;

import java.time.Instant;

/**
 * 强绑定真实 {@code ownerTenantId} 的 {@link OAuth2SubjectResolver} 实现：
 * <ul>
 *     <li>顶层匿名 {@code GET /oauth2/authorize} 恒返回 {@code null}，统一经 {@code req1} 跳转 SPA {@code /sso/consent}；</li>
 *     <li>两阶段桥接调用仅采信 {@link LoginHelper} 会话中的真实归属租户，绝不采信 {@code X-Tenant-Id} 观察态头；</li>
 *     <li>主会话注销交由 {@code SsoOAuth2LogoutEventListener} 在确认存在合法验签 {@code id_token_hint} 后执行。</li>
 * </ul>
 *
 * @author Ateng
 * @since 2026-12-15
 */
@RequiredArgsConstructor
public class SolidSsoSubjectResolver implements OAuth2SubjectResolver {

    private static final String DEFAULT_AUTHORIZE_PATH = "/oauth2/authorize";

    private final ObjectProvider<OAuth2ServerProperties> oauth2PropertiesProvider;
    private final ObjectProvider<SolidTenantProperties> tenantPropertiesProvider;

    @Override
    public OAuth2AuthenticatedSubject resolveCurrentSubject(HttpServletRequest request) {
        if (request != null && isAuthorizeEndpointRequest(request)) {
            return null;
        }
        try {
            if (!LoginHelper.isLogin(SolidConstants.ADMIN_LOGIN_TYPE)) {
                return null;
            }
            String userId = LoginHelper.getUserId(SolidConstants.ADMIN_LOGIN_TYPE);
            if (!StringUtils.hasText(userId)) {
                return null;
            }
            String ownerTenantId = resolveOwnerTenantId();
            if (!StringUtils.hasText(ownerTenantId)) {
                return null;
            }
            return OAuth2AuthenticatedSubject.builder()
                    .subjectId(userId.trim())
                    .tenantId(ownerTenantId)
                    .authenticatedAt(resolveAuthenticatedAt())
                    .build();
        } catch (RuntimeException ex) {
            return null;
        }
    }

    @Override
    public void logoutCurrentSession(HttpServletRequest request) {
        // 主会话注销由 SsoOAuth2LogoutEventListener 在验签 id_token_hint 通过后精确触发
    }

    private boolean isAuthorizeEndpointRequest(HttpServletRequest request) {
        OAuth2ServerProperties props = oauth2PropertiesProvider.getIfAvailable();
        String authorizePath = props != null
                && props.getEndpoints() != null
                && StringUtils.hasText(props.getEndpoints().getAuthorizePath())
                ? props.getEndpoints().getAuthorizePath().trim()
                : DEFAULT_AUTHORIZE_PATH;
        String uri = request.getRequestURI();
        String contextPath = request.getContextPath();
        if (StringUtils.hasText(contextPath) && uri != null && uri.startsWith(contextPath)) {
            uri = uri.substring(contextPath.length());
        }
        return authorizePath.equals(uri);
    }

    private String resolveOwnerTenantId() {
        String rawTenantId = LoginHelper.getTenantId(SolidConstants.ADMIN_LOGIN_TYPE);
        if (StringUtils.hasText(rawTenantId)) {
            return rawTenantId.trim();
        }
        SolidTenantProperties tenantProps = tenantPropertiesProvider.getIfAvailable();
        if (tenantProps == null || !tenantProps.isEnabled()) {
            return String.valueOf(SolidConstants.PLATFORM_TENANT_ID);
        }
        return null;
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
            // 非 Web 或会话元信息不可读时退回 null（由 prompt=login/max_age 策略 Fail-Closed 触发重登）
        }
        return null;
    }
}
