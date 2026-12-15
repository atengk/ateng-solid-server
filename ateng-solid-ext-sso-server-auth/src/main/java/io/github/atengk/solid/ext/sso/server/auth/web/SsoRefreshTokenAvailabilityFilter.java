package io.github.atengk.solid.ext.sso.server.auth.web;

import io.github.atengk.boot.oauth2.server.model.OAuth2RefreshToken;
import io.github.atengk.boot.oauth2.server.spi.OAuth2TokenStore;
import io.github.atengk.boot.oauth2.server.support.OAuth2TokenGenerator;
import io.github.atengk.solid.ext.sso.server.api.dto.SsoClientRuntimeDTO;
import io.github.atengk.solid.ext.sso.server.auth.cache.SsoAuthRuntimeCache;
import io.github.atengk.solid.system.api.dto.OidcUserClaimsDTO;
import io.github.atengk.solid.system.api.service.RemoteUserService;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import lombok.RequiredArgsConstructor;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.util.StringUtils;
import org.springframework.web.filter.OncePerRequestFilter;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.time.Clock;

/**
 * {@code /oauth2/token} 刷新令牌实时可用态兜底过滤器：
 * 覆盖含与不含 {@code openid} Scope 的全部 {@code refresh_token} 换票请求。
 * <p>
 * 仅对尚未轮换（{@code !isRotated()}）的活跃刷新令牌复核客户端、用户与租户实时状态，
 * 以完整保留底座对已轮换令牌的 Reuse Detection 全家自毁逻辑。
 * </p>
 *
 * @author Ateng
 * @since 2026-12-15
 */
@RequiredArgsConstructor
public class SsoRefreshTokenAvailabilityFilter extends OncePerRequestFilter {

    private static final String GRANT_REFRESH_TOKEN = "refresh_token";
    private static final String PARAM_GRANT_TYPE = "grant_type";
    private static final String PARAM_REFRESH_TOKEN = "refresh_token";
    private static final String INVALID_GRANT_BODY =
            "{\"error\":\"invalid_grant\",\"error_description\":\"账号、租户或客户端已停用，刷新令牌家族已吊销\"}";

    private final SsoAuthRuntimeCache runtimeCache;
    private final ObjectProvider<OAuth2TokenStore> tokenStoreProvider;
    private final ObjectProvider<RemoteUserService> remoteUserServiceProvider;
    private final ObjectProvider<Clock> clockProvider;

    @Override
    protected void doFilterInternal(
            HttpServletRequest request,
            HttpServletResponse response,
            FilterChain filterChain
    ) throws ServletException, IOException {
        if (!"POST".equalsIgnoreCase(request.getMethod())) {
            filterChain.doFilter(request, response);
            return;
        }
        HttpServletRequest downstream = request;
        String grantType = request.getParameter(PARAM_GRANT_TYPE);
        String rawRefreshToken = request.getParameter(PARAM_REFRESH_TOKEN);
        if (!StringUtils.hasText(grantType)) {
            ReplayableFormRequestWrapper wrapper = ReplayableFormRequestWrapper.wrapIfNeeded(request);
            if (wrapper != null) {
                downstream = wrapper;
                grantType = wrapper.getFormParam(PARAM_GRANT_TYPE);
                rawRefreshToken = wrapper.getFormParam(PARAM_REFRESH_TOKEN);
            }
        }
        if (!GRANT_REFRESH_TOKEN.equals(grantType) || !StringUtils.hasText(rawRefreshToken)) {
            filterChain.doFilter(downstream, response);
            return;
        }

        OAuth2TokenStore tokenStore = tokenStoreProvider.getIfAvailable();
        if (tokenStore == null) {
            filterChain.doFilter(downstream, response);
            return;
        }
        String tokenHash = OAuth2TokenGenerator.hashToken(rawRefreshToken.trim());
        OAuth2RefreshToken existingRt = tokenStore.findRefreshTokenByHash(tokenHash);
        // 未找到或已轮换令牌放行至底座核心，以完整触发 Reuse Detection
        if (existingRt == null || existingRt.isRotated() || !StringUtils.hasText(existingRt.getSubjectId())) {
            filterChain.doFilter(downstream, response);
            return;
        }

        if (!isClientAndSubjectActive(existingRt)) {
            Clock clock = clockProvider.getIfAvailable(Clock::systemUTC);
            tokenStore.revokeTokenFamily(existingRt.getFamilyId(), clock.instant());
            writeInvalidGrant(response);
            return;
        }
        filterChain.doFilter(downstream, response);
    }

    private boolean isClientAndSubjectActive(OAuth2RefreshToken rt) {
        SsoClientRuntimeDTO client = runtimeCache.getClient(rt.getClientId());
        if (client == null || !client.isEnabled()) {
            return false;
        }
        Long userId = parseLongOrNull(rt.getSubjectId());
        Long ownerTenantId = parseLongOrNull(rt.getTenantId());
        if (userId == null || ownerTenantId == null) {
            return false;
        }
        RemoteUserService remoteUserService = remoteUserServiceProvider.getIfAvailable();
        if (remoteUserService == null) {
            return false;
        }
        OidcUserClaimsDTO claims = remoteUserService.getOidcUserClaims(ownerTenantId, userId, false, false);
        return claims != null && claims.isTenantAvailable() && claims.isUserEnabled();
    }

    private static void writeInvalidGrant(HttpServletResponse response) throws IOException {
        response.setStatus(HttpServletResponse.SC_BAD_REQUEST);
        response.setCharacterEncoding(StandardCharsets.UTF_8.name());
        response.setContentType(MediaType.APPLICATION_JSON_VALUE);
        response.setHeader(HttpHeaders.CACHE_CONTROL, "no-store");
        response.setHeader(HttpHeaders.PRAGMA, "no-cache");
        response.getWriter().write(INVALID_GRANT_BODY);
        response.getWriter().flush();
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
