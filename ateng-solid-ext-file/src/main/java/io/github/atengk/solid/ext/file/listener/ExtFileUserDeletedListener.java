package io.github.atengk.solid.ext.file.listener;

import io.github.atengk.solid.common.event.UserDeletedEvent;
import io.github.atengk.solid.ext.file.service.ExtFileShareService;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.context.event.EventListener;
import org.springframework.util.CollectionUtils;

/**
 * 员工删除联动监听器：保留离职员工历史上传的业务台账附件（{@code ext_file}），
 * 同时自动撤销其名下全部仍处于生效态（{@code ACTIVE}）的受控外链分享。
 *
 * @author Ateng
 * @since 2026-12-30
 */
@Slf4j
@RequiredArgsConstructor
public class ExtFileUserDeletedListener {

    private final ExtFileShareService extFileShareService;

    /**
     * 响应用户逻辑删除事件，按归属租户自动批量撤销被删除用户创建的全部活跃外链。
     *
     * @param event 用户删除事件
     */
    @EventListener
    public void onUserDeleted(UserDeletedEvent event) {
        if (event == null || event.getTenantId() == null || CollectionUtils.isEmpty(event.getUserIds())) {
            return;
        }
        Long tenantId = event.getTenantId();
        for (Long userId : event.getUserIds()) {
            if (userId == null || userId <= 0L) {
                continue;
            }
            try {
                int revoked = extFileShareService.revokeActiveSharesForDeletedUser(tenantId, userId);
                if (revoked > 0) {
                    log.info("用户删除联动已自动撤销其名下有效文件外链: tenantId={}, userId={}, revokedCount={}",
                            tenantId, userId, revoked);
                }
            } catch (RuntimeException ex) {
                log.warn("用户删除联动撤销文件外链异常（已隔离不阻断删人）: tenantId={}, userId={}", tenantId, userId, ex);
            }
        }
    }
}
