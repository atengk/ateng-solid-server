package io.github.atengk.solid.ext.open.platform.web;

import io.github.atengk.boot.core.context.TenantContextHolder;
import io.github.atengk.solid.common.spi.open.OpenAppContextHolder;
import io.github.atengk.solid.common.spi.open.OpenAppPrincipal;
import io.github.atengk.solid.common.spi.open.OpenPlatformScope;
import io.github.atengk.solid.common.spi.open.ScopeMatchMode;
import io.github.atengk.solid.ext.open.platform.enums.ExtOpenPlatformResultCode;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.core.annotation.AnnotatedElementUtils;
import org.springframework.http.HttpStatus;
import org.springframework.util.StringUtils;
import org.springframework.web.method.HandlerMethod;
import org.springframework.web.servlet.HandlerInterceptor;

import java.io.IOException;
import java.util.Set;

/**
 * 入站开放 API（{@code /open/**}）路径级 Fail-Closed Scope 授权拦截器。
 * <p>
 * 强制校验：已验权主体存在、工作租户锁定至应用所属租户（防止同源管理端会话叠加篡改租户），
 * 且目标控制器方法或类必须显式声明 {@link OpenPlatformScope}，未标注或应用 Scope 不足一律拒止返回 {@code 403}。
 * </p>
 *
 * @author Ateng
 * @since 2026-12-12
 */
public class OpenPlatformScopeInterceptor implements HandlerInterceptor {

    @Override
    public boolean preHandle(
            HttpServletRequest request,
            HttpServletResponse response,
            Object handler
    ) throws IOException {
        if (!(handler instanceof HandlerMethod handlerMethod)) {
            return true;
        }

        OpenAppPrincipal principal = resolvePrincipal(request);
        if (principal == null) {
            recordRejectAndWrite(request, response, "缺少有效开放应用认证主体");
            return false;
        }

        // 纵深防线：再次锁定应用所属权威工作租户，防止前置 MVC 安全拦截器受顺带管理会话影响
        TenantContextHolder.setTenantId(principal.tenantId());

        OpenPlatformScope scopeAnnotation = AnnotatedElementUtils.findMergedAnnotation(
                handlerMethod.getMethod(), OpenPlatformScope.class
        );
        if (scopeAnnotation == null) {
            scopeAnnotation = AnnotatedElementUtils.findMergedAnnotation(
                    handlerMethod.getBeanType(), OpenPlatformScope.class
            );
        }
        if (scopeAnnotation == null || scopeAnnotation.value().length == 0) {
            recordRejectAndWrite(request, response, "目标开放接口未声明 @OpenPlatformScope 授权要求");
            return false;
        }

        if (!matchesScopes(principal.scopes(), scopeAnnotation.value(), scopeAnnotation.mode())) {
            recordRejectAndWrite(request, response, "应用未获得所需 Scope 授权");
            return false;
        }
        return true;
    }

    private static OpenAppPrincipal resolvePrincipal(HttpServletRequest request) {
        OpenAppPrincipal current = OpenAppContextHolder.get();
        if (current != null) {
            return current;
        }
        Object attr = request.getAttribute(OpenPlatformAuthFilter.PRINCIPAL_ATTR);
        if (attr instanceof OpenAppPrincipal principal) {
            OpenAppContextHolder.set(principal);
            return principal;
        }
        return null;
    }

    private static boolean matchesScopes(
            Set<String> grantedScopes,
            String[] requiredScopes,
            ScopeMatchMode mode
    ) {
        if (grantedScopes == null || grantedScopes.isEmpty() || requiredScopes == null || requiredScopes.length == 0) {
            return false;
        }
        if (mode == ScopeMatchMode.ANY) {
            for (String required : requiredScopes) {
                if (StringUtils.hasText(required) && grantedScopes.contains(required.trim())) {
                    return true;
                }
            }
            return false;
        }
        for (String required : requiredScopes) {
            if (!StringUtils.hasText(required) || !grantedScopes.contains(required.trim())) {
                return false;
            }
        }
        return true;
    }

    private static void recordRejectAndWrite(
            HttpServletRequest request,
            HttpServletResponse response,
            String errorMsg
    ) throws IOException {
        request.setAttribute(
                OpenPlatformAuthFilter.AUDIT_BIZ_CODE_ATTR,
                ExtOpenPlatformResultCode.OPEN_SCOPE_FORBIDDEN.getCode()
        );
        request.setAttribute(OpenPlatformAuthFilter.AUDIT_ERROR_MSG_ATTR, errorMsg);
        OpenPlatformAuthFilter.writeRejectResponse(
                response,
                HttpStatus.FORBIDDEN,
                ExtOpenPlatformResultCode.OPEN_SCOPE_FORBIDDEN
        );
    }
}
