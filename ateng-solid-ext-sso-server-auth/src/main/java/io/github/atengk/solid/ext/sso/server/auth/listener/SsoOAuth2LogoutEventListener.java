package io.github.atengk.solid.ext.sso.server.auth.listener;

import io.github.atengk.boot.oauth2.server.event.OAuth2LogoutEvent;
import io.github.atengk.boot.satoken.util.LoginHelper;
import io.github.atengk.solid.common.constant.SolidConstants;
import io.github.atengk.solid.ext.sso.server.auth.web.SsoLogoutHintContextFilter;
import lombok.extern.slf4j.Slf4j;
import org.springframework.context.event.EventListener;
import org.springframework.util.StringUtils;

/**
 * {@link OAuth2LogoutEvent} 主会话单点登出联动监听者：
 * <p>
 * 仅当请求携带经底座 RS256 验签通过的 {@code id_token_hint}（失败会直接抛异常而不发布本事件）时，
 * 才按 {@code (tenantId, subjectId)} 精确注销 {@code admin} 主会话，严禁无 hint 裸请求误踢无关主会话。
 * </p>
 *
 * @author Ateng
 * @since 2026-12-15
 */
@Slf4j
public class SsoOAuth2LogoutEventListener {

    /**
     * 响应 OIDC RP-Initiated Logout 事件并按需精确注销用户主会话。
     *
     * @param event 底座发布的登出事件
     */
    @EventListener
    public void onOAuth2Logout(OAuth2LogoutEvent event) {
        if (event == null || !SsoLogoutHintContextFilter.hasIdTokenHintInCurrentRequest()) {
            return;
        }
        String subjectId = event.getSubjectId();
        String tenantId = event.getTenantId();
        if (!StringUtils.hasText(subjectId) || !StringUtils.hasText(tenantId)) {
            return;
        }
        String compositeLoginId = LoginHelper.buildCompositeLoginId(tenantId.trim(), subjectId.trim());
        try {
            LoginHelper.logoutByLoginType(SolidConstants.ADMIN_LOGIN_TYPE, compositeLoginId);
        } catch (RuntimeException ex) {
            log.warn("OIDC RP-Initiated Logout 联动注销主会话失败: tenantId={}, subjectId={}", tenantId, subjectId, ex);
        }
    }
}
