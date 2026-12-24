package io.github.atengk.solid.security;

import io.github.atengk.boot.core.exception.BusinessException;
import io.github.atengk.boot.satoken.util.LoginHelper;
import io.github.atengk.solid.common.constant.SolidConstants;
import io.github.atengk.solid.common.properties.SolidTenantProperties;
import io.github.atengk.solid.system.api.service.RemoteTenantService;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import lombok.RequiredArgsConstructor;
import org.springframework.util.StringUtils;
import org.springframework.web.servlet.HandlerInterceptor;

/**
 * 租户运行时可用性拦截器（始终装配，运行于 {@code AtengSaTokenInterceptor} 之后）：
 * 按请求路径区分管理端（{@code admin}）与 C 端（{@code app}）登录体系，校验普通租户登录态归属租户是否在当前模式及运行时可用，
 * 多租户已关闭或租户停用/过期时立即注销对应体系会话并抛出 {@code 101005}。
 *
 * @author Ateng
 * @since 2026-11-25
 */
@RequiredArgsConstructor
public class TenantAvailabilityInterceptor implements HandlerInterceptor {

    private final RemoteTenantService remoteTenantService;
    private final SolidTenantProperties solidTenantProperties;

    @Override
    public boolean preHandle(HttpServletRequest request, HttpServletResponse response, Object handler) {
        String loginType = resolveLoginType(request);
        if (!LoginHelper.isLogin(loginType)) {
            return true;
        }
        String ownerTenantId = LoginHelper.getTenantId(loginType);
        if (!StringUtils.hasText(ownerTenantId)
                || SolidConstants.PLATFORM_TENANT_ID_STR.equals(ownerTenantId.trim())) {
            return true;
        }
        if (solidTenantProperties == null || !solidTenantProperties.isEnabled()) {
            LoginHelper.logout(loginType);
            throw new BusinessException(SolidConstants.TENANT_UNAVAILABLE_CODE, SolidConstants.TENANT_UNAVAILABLE_MSG);
        }
        Long tenantId = parseTenantId(ownerTenantId);
        if (tenantId == null || !remoteTenantService.isTenantAvailable(tenantId)) {
            LoginHelper.logout(loginType);
            throw new BusinessException(SolidConstants.TENANT_UNAVAILABLE_CODE, SolidConstants.TENANT_UNAVAILABLE_MSG);
        }
        return true;
    }

    private static String resolveLoginType(HttpServletRequest request) {
        if (request == null) {
            return SolidConstants.ADMIN_LOGIN_TYPE;
        }
        String path = request.getServletPath();
        if (!StringUtils.hasText(path)) {
            path = request.getRequestURI();
        }
        if (StringUtils.hasText(path) && ("/app".equals(path) || path.startsWith("/app/"))) {
            return SolidConstants.APP_LOGIN_TYPE;
        }
        return SolidConstants.ADMIN_LOGIN_TYPE;
    }

    private static Long parseTenantId(String tenantId) {
        try {
            return Long.parseLong(tenantId.trim());
        } catch (NumberFormatException ex) {
            return null;
        }
    }
}
