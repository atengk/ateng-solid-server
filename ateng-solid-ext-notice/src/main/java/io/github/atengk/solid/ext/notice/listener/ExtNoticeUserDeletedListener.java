package io.github.atengk.solid.ext.notice.listener;

import io.github.atengk.solid.common.event.UserDeletedEvent;
import io.github.atengk.solid.ext.notice.service.ExtNoticePreferenceService;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.context.event.EventListener;
import org.springframework.util.CollectionUtils;

/**
 * 员工删除联动监听器：自动物理清理被删除用户在对应归属租户下的跨端通知免打扰偏好配置。
 *
 * @author Ateng
 * @since 2026-12-30
 */
@Slf4j
@RequiredArgsConstructor
public class ExtNoticeUserDeletedListener {

    private final ExtNoticePreferenceService preferenceService;

    /**
     * 响应用户批量逻辑删除事件，按租户自动物理清理离职用户的免打扰偏好。
     *
     * @param event 用户删除领域事件
     */
    @EventListener
    public void onUserDeleted(UserDeletedEvent event) {
        if (event == null || event.getTenantId() == null || CollectionUtils.isEmpty(event.getUserIds())) {
            return;
        }
        try {
            int deleted = preferenceService.deletePreferencesForUsers(event.getTenantId(), event.getUserIds());
            if (deleted > 0) {
                log.info("用户删除联动已清理跨端通知免打扰偏好: tenantId={}, deletedCount={}",
                        event.getTenantId(), deleted);
            }
        } catch (RuntimeException ex) {
            log.warn("用户删除联动清理通知免打扰偏好异常（已隔离不阻断删人）: tenantId={}, error={}",
                    event.getTenantId(), ex.getMessage(), ex);
        }
    }
}
