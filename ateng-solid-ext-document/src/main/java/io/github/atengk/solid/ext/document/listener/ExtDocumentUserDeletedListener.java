package io.github.atengk.solid.ext.document.listener;

import io.github.atengk.solid.common.event.UserDeletedEvent;
import io.github.atengk.solid.ext.document.service.DocSealService;
import lombok.RequiredArgsConstructor;
import org.springframework.context.event.EventListener;

/**
 * 系统用户批量逻辑删除事件监听者：同步逻辑删除离职或被删用户在目标租户下的全部
 * {@code PERSONAL} 个人视觉印章，并在事务提交后清理对象存储中的个人签名章图片资产。
 *
 * @author Ateng
 * @since 2026-12-17
 */
@RequiredArgsConstructor
public class ExtDocumentUserDeletedListener {

    private final DocSealService docSealService;

    /**
     * 响应 {@link UserDeletedEvent} 自动清理已删除用户的全部个人视觉印章及图片资产。
     *
     * @param event 用户批量删除领域事件
     */
    @EventListener
    public void onUserDeleted(UserDeletedEvent event) {
        if (event == null) {
            return;
        }
        docSealService.cleanupPersonalSealsForDeletedUsers(event.getTenantId(), event.getUserIds());
    }
}
