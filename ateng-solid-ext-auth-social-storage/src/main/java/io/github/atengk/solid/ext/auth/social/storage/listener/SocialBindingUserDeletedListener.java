package io.github.atengk.solid.ext.auth.social.storage.listener;

import io.github.atengk.solid.common.event.UserDeletedEvent;
import io.github.atengk.solid.ext.auth.social.storage.service.SocialBindingStorageService;
import lombok.RequiredArgsConstructor;
import org.springframework.context.event.EventListener;

/**
 * 系统用户批量逻辑删除事件监听者：依托单体与微服务系统壳同进程同库不变量，
 * 在同一物理事务内原子软删关联的第三方社交账号绑定，避免产生不可解绑的孤儿占坑记录。
 *
 * @author Ateng
 * @since 2026-12-08
 */
@RequiredArgsConstructor
public class SocialBindingUserDeletedListener {

    private final SocialBindingStorageService socialBindingStorageService;

    /**
     * 同步处理 {@link UserDeletedEvent} 并软删已删除用户的社交账号绑定。
     *
     * @param event 用户批量删除领域事件
     */
    @EventListener
    public void onUserDeleted(UserDeletedEvent event) {
        if (event == null) {
            return;
        }
        socialBindingStorageService.deleteBindingsForDeletedUsers(event.getTenantId(), event.getUserIds());
    }
}
