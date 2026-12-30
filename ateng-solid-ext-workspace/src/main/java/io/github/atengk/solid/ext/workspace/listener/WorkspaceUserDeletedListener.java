package io.github.atengk.solid.ext.workspace.listener;

import io.github.atengk.solid.common.event.UserDeletedEvent;
import io.github.atengk.solid.ext.workspace.service.WorkspaceSyncService;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.context.event.EventListener;
import org.springframework.util.CollectionUtils;

/**
 * 员工离职删除联动监听器：响应 {@link UserDeletedEvent} 物理清空离职用户在对应归属租户下
 * 4 张个人工作空间表（便签、待办、文本片段与同步游标）的全部私有数据。
 *
 * @author Ateng
 * @since 2026-12-30
 */
@Slf4j
@RequiredArgsConstructor
public class WorkspaceUserDeletedListener {

    private final WorkspaceSyncService workspaceSyncService;

    /**
     * 监听系统用户批量逻辑删除事件并物理清理关联个人效率空间数据（异常隔离不阻断主删人事务）。
     *
     * @param event 用户批量删除领域事件
     */
    @EventListener
    public void onUserDeleted(UserDeletedEvent event) {
        if (event == null || event.getTenantId() == null || CollectionUtils.isEmpty(event.getUserIds())) {
            return;
        }
        try {
            int purgedRows = workspaceSyncService.purgeForDeletedUsers(event.getTenantId(), event.getUserIds());
            if (purgedRows > 0) {
                log.info("用户删除联动已物理清空个人工作空间数据: tenantId={}, userCount={}, purgedRows={}",
                        event.getTenantId(), event.getUserIds().size(), purgedRows);
            }
        } catch (RuntimeException ex) {
            log.warn("用户删除联动清理个人工作空间数据异常（已隔离不阻断删人）: tenantId={}, error={}",
                    event.getTenantId(), ex.getMessage(), ex);
        }
    }
}
