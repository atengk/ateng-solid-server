package io.github.atengk.solid.ext.desktop.listener;

import io.github.atengk.solid.common.event.UserDeletedEvent;
import io.github.atengk.solid.ext.desktop.service.DesktopDeviceService;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.context.event.EventListener;
import org.springframework.util.CollectionUtils;

/**
 * 员工离职删除联动监听器：响应 {@link UserDeletedEvent} 自动将离职员工在对应归属租户下的
 * 全部活跃及已吊销桌面终端推进为 {@code WIPE_PENDING} 并执行设备级强退，保障离线隔离库可靠销毁。
 *
 * @author Ateng
 * @since 2026-12-30
 */
@Slf4j
@RequiredArgsConstructor
public class DesktopDeviceUserDeletedListener {

    private final DesktopDeviceService desktopDeviceService;

    /**
     * 监听系统用户批量逻辑删除事件并推进关联桌面终端进入远程待擦除态（异常隔离不阻断主删人事务）。
     *
     * @param event 用户批量删除领域事件
     */
    @EventListener
    public void onUserDeleted(UserDeletedEvent event) {
        if (event == null || event.getTenantId() == null || CollectionUtils.isEmpty(event.getUserIds())) {
            return;
        }
        try {
            int markedCount = desktopDeviceService.markDevicesWipePendingForDeletedUsers(
                    event.getTenantId(), event.getUserIds()
            );
            if (markedCount > 0) {
                log.info("用户删除联动已将离职员工桌面终端转入待远程擦除态: tenantId={}, userCount={}, markedDevices={}",
                        event.getTenantId(), event.getUserIds().size(), markedCount);
            }
        } catch (RuntimeException ex) {
            log.warn("用户删除联动推进桌面终端远程擦除态异常（已隔离不阻断删人）: tenantId={}, error={}",
                    event.getTenantId(), ex.getMessage(), ex);
        }
    }
}
