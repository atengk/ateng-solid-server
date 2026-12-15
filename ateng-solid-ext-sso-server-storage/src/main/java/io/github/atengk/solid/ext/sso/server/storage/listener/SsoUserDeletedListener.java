package io.github.atengk.solid.ext.sso.server.storage.listener;

import io.github.atengk.solid.common.event.UserDeletedEvent;
import io.github.atengk.solid.ext.sso.server.storage.service.SsoGrantService;
import lombok.RequiredArgsConstructor;
import org.springframework.context.event.EventListener;

/**
 * 系统用户批量逻辑删除事件监听者：在同一物理事务内清理关联的 {@code ext_sso_user_consent} 记录，
 * 并在事务提交后广播 {@code SUBJECT_REVOKE} 级联吊销对应活跃 SSO 令牌家族。
 *
 * @author Ateng
 * @since 2026-12-15
 */
@RequiredArgsConstructor
public class SsoUserDeletedListener {

    private final SsoGrantService ssoGrantService;

    /**
     * 处理 {@link UserDeletedEvent} 并物理清理被删除用户的授权同意记录。
     *
     * @param event 用户删除领域事件
     */
    @EventListener
    public void onUserDeleted(UserDeletedEvent event) {
        if (event == null) {
            return;
        }
        ssoGrantService.deleteConsentsForDeletedUsers(event.getTenantId(), event.getUserIds());
    }
}
