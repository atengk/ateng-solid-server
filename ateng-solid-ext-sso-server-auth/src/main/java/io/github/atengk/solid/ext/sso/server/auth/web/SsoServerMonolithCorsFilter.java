package io.github.atengk.solid.ext.sso.server.auth.web;

import io.github.atengk.solid.ext.sso.server.api.properties.SolidExtSsoServerProperties;
import io.github.atengk.solid.ext.sso.server.api.support.SsoCustomSchemeSupport;
import io.github.atengk.solid.ext.sso.server.auth.cache.SsoAuthRuntimeCache;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.util.StringUtils;
import org.springframework.web.filter.OncePerRequestFilter;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.Collections;
import java.util.Set;

/**
 * 单体模式独立路径级动态 CORS 过滤器，仅接管 5 个标准 OIDC/OAuth2 跨源端点，零污染全局 {@code CorsOriginProvider} 与 {@code /admin/**}。
 *
 * @author Ateng
 * @since 2026-12-15
 */
public class SsoServerMonolithCorsFilter extends OncePerRequestFilter {

    public static final String WELL_KNOWN_DISCOVERY = "/.well-known/openid-configuration";
    public static final String WELL_KNOWN_JWKS = "/.well-known/jwks.json";
    public static final String OAUTH2_TOKEN = "/oauth2/token";
    public static final String OAUTH2_USERINFO = "/oauth2/userinfo";
    public static final String OAUTH2_REVOKE = "/oauth2/revoke";

    private static final Set<String> PUBLIC_READ_ONLY_PATHS = Set.of(WELL_KNOWN_DISCOVERY, WELL_KNOWN_JWKS);
    private static final Set<String> DYNAMIC_CLIENT_ORIGIN_PATHS = Set.of(OAUTH2_TOKEN, OAUTH2_USERINFO, OAUTH2_REVOKE);
    private static final String FORBIDDEN_BODY =
            "{\"error\":\"invalid_origin\",\"error_description\":\"Origin 未在启用客户端 allowed_origins 白名单中\"}";

    private final SsoAuthRuntimeCache runtimeCache;
    private final SolidExtSsoServerProperties properties;

    /**
     * 构造单体路径级动态 CORS 过滤器（默认空自定义 Scheme 白名单，保持 Fail-Closed）。
     *
     * @param runtimeCache 运行时短缓存
     */
    public SsoServerMonolithCorsFilter(SsoAuthRuntimeCache runtimeCache) {
        this(runtimeCache, null);
    }

    /**
     * 构造支持受控自定义 Scheme 白名单的单体路径级动态 CORS 过滤器。
     *
     * @param runtimeCache 运行时短缓存
     * @param properties   统一身份源配置属性（可空）
     */
    public SsoServerMonolithCorsFilter(
            SsoAuthRuntimeCache runtimeCache,
            SolidExtSsoServerProperties properties
    ) {
        this.runtimeCache = runtimeCache;
        this.properties = properties;
    }

    @Override
    protected void doFilterInternal(
            HttpServletRequest request,
            HttpServletResponse response,
            FilterChain filterChain
    ) throws ServletException, IOException {
        String path = normalizeRequestPath(request);
        boolean isPublicReadOnly = PUBLIC_READ_ONLY_PATHS.contains(path);
        boolean isDynamicClient = DYNAMIC_CLIENT_ORIGIN_PATHS.contains(path);
        if (!isPublicReadOnly && !isDynamicClient) {
            filterChain.doFilter(request, response);
            return;
        }

        if (isPublicReadOnly) {
            response.setHeader(HttpHeaders.ACCESS_CONTROL_ALLOW_ORIGIN, "*");
            response.setHeader(HttpHeaders.ACCESS_CONTROL_ALLOW_METHODS, "GET, HEAD, OPTIONS");
            response.setHeader(HttpHeaders.ACCESS_CONTROL_MAX_AGE, "600");
            if (isOptions(request)) {
                response.setStatus(HttpServletResponse.SC_OK);
                response.setContentLength(0);
                return;
            }
            filterChain.doFilter(request, response);
            return;
        }

        String originHeader = request.getHeader(HttpHeaders.ORIGIN);
        if (!StringUtils.hasText(originHeader)) {
            filterChain.doFilter(request, response);
            return;
        }
        Set<String> allowedCustomSchemes = resolveAllowedCustomSchemes();
        String normalizedOrigin = SsoCustomSchemeSupport.normalizeOrigin(originHeader.trim(), allowedCustomSchemes);
        if (normalizedOrigin == null || !isOriginRegistered(normalizedOrigin, allowedCustomSchemes)) {
            response.setStatus(HttpServletResponse.SC_FORBIDDEN);
            response.setCharacterEncoding(StandardCharsets.UTF_8.name());
            response.setContentType(MediaType.APPLICATION_JSON_VALUE);
            response.getWriter().write(FORBIDDEN_BODY);
            response.getWriter().flush();
            return;
        }

        response.setHeader(HttpHeaders.ACCESS_CONTROL_ALLOW_ORIGIN, normalizedOrigin);
        response.addHeader(HttpHeaders.VARY, HttpHeaders.ORIGIN);
        response.setHeader(HttpHeaders.ACCESS_CONTROL_ALLOW_METHODS, "GET, POST, OPTIONS");
        response.setHeader(HttpHeaders.ACCESS_CONTROL_ALLOW_HEADERS, "Authorization, Content-Type");
        response.setHeader(HttpHeaders.ACCESS_CONTROL_MAX_AGE, "600");
        if (isOptions(request)) {
            response.setStatus(HttpServletResponse.SC_OK);
            response.setContentLength(0);
            return;
        }
        filterChain.doFilter(request, response);
    }

    private Set<String> resolveAllowedCustomSchemes() {
        return properties != null
                ? properties.resolveNormalizedAllowedCustomSchemes()
                : Collections.emptySet();
    }

    private boolean isOriginRegistered(String normalizedOrigin, Set<String> allowedCustomSchemes) {
        Set<String> allowedOrigins = runtimeCache.getAllowedOrigins();
        if (allowedOrigins == null || allowedOrigins.isEmpty()) {
            return false;
        }
        if (allowedOrigins.contains(normalizedOrigin)) {
            return true;
        }
        for (String candidate : allowedOrigins) {
            if (!StringUtils.hasText(candidate)) {
                continue;
            }
            String normalizedCandidate = SsoCustomSchemeSupport.normalizeOrigin(candidate.trim(), allowedCustomSchemes);
            if (normalizedOrigin.equals(normalizedCandidate)) {
                return true;
            }
        }
        return false;
    }

    private static boolean isOptions(HttpServletRequest request) {
        return "OPTIONS".equalsIgnoreCase(request.getMethod());
    }

    private static String normalizeRequestPath(HttpServletRequest request) {
        String uri = request.getRequestURI();
        String ctx = request.getContextPath();
        if (StringUtils.hasText(ctx) && uri != null && uri.startsWith(ctx)) {
            return uri.substring(ctx.length());
        }
        return uri != null ? uri : "";
    }
}
