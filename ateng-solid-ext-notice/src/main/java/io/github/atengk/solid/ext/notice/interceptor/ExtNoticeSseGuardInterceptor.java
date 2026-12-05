package io.github.atengk.solid.ext.notice.interceptor;

import io.github.atengk.boot.core.exception.BusinessException;
import io.github.atengk.solid.ext.notice.enums.ExtNoticeResultCode;
import io.github.atengk.solid.ext.notice.properties.SolidExtNoticeProperties;
import io.github.atengk.solid.ext.notice.support.ExtNoticePersonalAccessSupport;
import io.github.atengk.solid.ext.notice.support.ExtNoticePersonalAccessSupport.PersonalActor;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import lombok.RequiredArgsConstructor;
import org.springframework.web.servlet.HandlerInterceptor;

import java.util.Locale;

/**
 * 通知 SSE 实时流（{@code /admin/ext/notice/stream}）高优先级前置安全守卫拦截器：
 * 拦截身份查询参数伪造（{@code ?userId}/{@code ?tenantId}）、强制核验主开关与实时子开关双重启用，
 * 并基于登录人归属租户（{@code ownerTenantId}）裁决套餐准入权限。
 *
 * @author Ateng
 * @since 2026-12-05
 */
@RequiredArgsConstructor
public class ExtNoticeSseGuardInterceptor implements HandlerInterceptor {

    private static final String PARAM_USER_ID = "userid";
    private static final String PARAM_USER_ID_SNAKE = "user_id";
    private static final String PARAM_TENANT_ID = "tenantid";
    private static final String PARAM_TENANT_ID_SNAKE = "tenant_id";

    private final SolidExtNoticeProperties noticeProperties;
    private final ExtNoticePersonalAccessSupport personalAccessSupport;

    @Override
    public boolean preHandle(HttpServletRequest request, HttpServletResponse response, Object handler) {
        // 1. 严格禁收任何 ?userId / ?tenantId 查询覆盖参数（底座 #1202 已拦截冲突参数，应用层进一步零容忍透传）
        if (hasIdentityOverrideQueryParam(request)) {
            throw new BusinessException(
                    ExtNoticeResultCode.NOTICE_REALTIME_FORBIDDEN,
                    "实时通道严禁通过查询参数指定 userId 或 tenantId"
            );
        }

        // 2. 必须同时启用主开关与实时子开关，严禁只开实时子开关裸露 SSE 端点
        if (!noticeProperties.isEnabled() || !noticeProperties.isRealtimeEnabled()) {
            throw new BusinessException(
                    ExtNoticeResultCode.NOTICE_REALTIME_FORBIDDEN,
                    "通知实时通道未启用或主开关已关闭"
            );
        }

        // 3. 核验管理端登录态与登录人归属租户套餐权限（超管观察态锁定 0L）
        PersonalActor actor = personalAccessSupport.requireAuthenticatedOwner();
        if (!personalAccessSupport.isOwnerTenantPackageGranted(actor.ownerTenantId())) {
            throw new BusinessException(
                    ExtNoticeResultCode.NOTICE_REALTIME_FORBIDDEN,
                    "当前归属租户未开通通知公告扩展权限"
            );
        }
        return true;
    }

    private static boolean hasIdentityOverrideQueryParam(HttpServletRequest request) {
        if (request == null) {
            return false;
        }
        for (String paramName : request.getParameterMap().keySet()) {
            if (paramName == null) {
                continue;
            }
            String normalized = paramName.trim().toLowerCase(Locale.ROOT);
            if (PARAM_USER_ID.equals(normalized)
                    || PARAM_USER_ID_SNAKE.equals(normalized)
                    || PARAM_TENANT_ID.equals(normalized)
                    || PARAM_TENANT_ID_SNAKE.equals(normalized)) {
                return true;
            }
        }
        return false;
    }
}
