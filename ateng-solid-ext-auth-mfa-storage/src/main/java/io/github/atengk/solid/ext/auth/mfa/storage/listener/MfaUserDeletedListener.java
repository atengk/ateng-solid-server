package io.github.atengk.solid.ext.auth.mfa.storage.listener;

import io.github.atengk.solid.common.event.UserDeletedEvent;
import io.github.atengk.solid.ext.auth.mfa.storage.service.MfaCredentialStorageService;
import lombok.RequiredArgsConstructor;
import org.springframework.context.event.EventListener;

/**
 * 系统用户批量逻辑删除事件监听者：依托单体与微服务系统壳同进程同库不变量，
 * 在同一物理事务内同步清理关联的 {@code ext_user_mfa}、{@code ext_user_mfa_recovery} 与防重放水位。
 *
 * @author Ateng
 * @since 2026-12-11
 */
@RequiredArgsConstructor
public class MfaUserDeletedListener {

    private final MfaCredentialStorageService credentialStorageService;

    /**
     * 同步处理 {@link UserDeletedEvent} 并清理已删除用户的全部 MFA 凭据、恢复码及防重放状态。
     *
     * @param event 用户批量删除领域事件
     */
    @EventListener
    public void onUserDeleted(UserDeletedEvent event) {
        if (event == null) {
            return;
        }
        credentialStorageService.deleteCredentialsForDeletedUsers(event.getTenantId(), event.getUserIds());
    }
}
