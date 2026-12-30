package io.github.atengk.solid.ext.workflow.listener;

import io.github.atengk.solid.common.event.UserDeletedEvent;
import io.github.atengk.solid.ext.workflow.service.WorkflowApprovalPhraseService;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.context.event.EventListener;
import org.springframework.util.CollectionUtils;

/**
 * 员工删除联动清理个人常用审批语监听器。
 * <p>
 * 仅物理清理离职用户的个人偏好常用语（{@code ext_wf_approval_phrase}），
 * 严禁改动任何在途审批流程实例、待办任务或历史审计流水。
 * </p>
 *
 * @author Ateng
 * @since 2026-12-30
 */
@Slf4j
@RequiredArgsConstructor
public class WorkflowApprovalPhraseUserDeletedListener {

    private final WorkflowApprovalPhraseService approvalPhraseService;

    /**
     * 响应用户批量逻辑删除事件，物理清理其个人常用审批语。
     *
     * @param event 用户逻辑删除领域事件
     */
    @EventListener
    public void onUserDeleted(UserDeletedEvent event) {
        if (event == null || event.getTenantId() == null || CollectionUtils.isEmpty(event.getUserIds())) {
            return;
        }
        try {
            int deleted = approvalPhraseService.deletePhrasesForUsers(event.getTenantId(), event.getUserIds());
            if (deleted > 0) {
                log.info("用户删除联动已清理个人常用审批语: tenantId={}, deletedCount={}",
                        event.getTenantId(), deleted);
            }
        } catch (RuntimeException ex) {
            log.warn("用户删除联动清理个人常用审批语异常（已隔离不阻断删人）: tenantId={}, error={}",
                    event.getTenantId(), ex.getMessage(), ex);
        }
    }
}
