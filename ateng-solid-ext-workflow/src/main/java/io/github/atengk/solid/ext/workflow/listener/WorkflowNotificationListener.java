package io.github.atengk.solid.ext.workflow.listener;

import io.github.atengk.boot.core.context.TenantContextHolder;
import io.github.atengk.boot.workflow.enums.ProcessInstanceStatus;
import io.github.atengk.boot.workflow.enums.WorkflowActionType;
import io.github.atengk.boot.workflow.event.CcCreatedEvent;
import io.github.atengk.boot.workflow.event.ProcessCompletedEvent;
import io.github.atengk.boot.workflow.event.TaskCompletedEvent;
import io.github.atengk.boot.workflow.event.TaskCreatedEvent;
import io.github.atengk.boot.workflow.model.domain.ProcessInstance;
import io.github.atengk.boot.workflow.spi.repository.ProcessInstanceRepository;
import io.github.atengk.solid.common.event.UserDeletedEvent;
import io.github.atengk.solid.common.spi.message.MessageSendCommand;
import io.github.atengk.solid.common.spi.message.MessageSendService;
import io.github.atengk.solid.common.spi.message.NoopMessageSendService;
import io.github.atengk.solid.common.spi.notice.NoticeSendCommand;
import io.github.atengk.solid.common.spi.notice.NoticeSendService;
import io.github.atengk.solid.ext.workflow.api.properties.SolidExtWorkflowProperties;
import io.github.atengk.solid.ext.workflow.support.WorkflowContextSupport;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.context.event.EventListener;
import org.springframework.util.CollectionUtils;
import org.springframework.util.StringUtils;

import java.time.LocalDateTime;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 审批工作流事务提交后通知联动与离职协同监听器。
 * <p>
 * <ul>
 *     <li>响应底座提交后事件（{@link TaskCreatedEvent} / {@link CcCreatedEvent} /
 *         {@link TaskCompletedEvent} / {@link ProcessCompletedEvent}），按 {@code NoticeSendService}（无则 Noop）
 *         及 Opt-in 模板编码下的 {@code MessageSendService#sendAfterCommit} 派发非阻断通知；</li>
 *     <li>所有通知发送逻辑均以 {@code try/catch} 严密隔离，绝不因通知链路抖动或异常导致审批主事务回滚；</li>
 *     <li>监听 {@link UserDeletedEvent} 仅记录合规审计日志，严禁破坏性删改或自动终结在途实例与待办任务。</li>
 * </ul>
 * </p>
 *
 * @author Ateng
 * @since 2026-12-15
 */
@Slf4j
@RequiredArgsConstructor
public class WorkflowNotificationListener {

    private final SolidExtWorkflowProperties properties;
    private final ProcessInstanceRepository instanceRepository;
    private final ObjectProvider<NoticeSendService> noticeSendServiceProvider;
    private final ObjectProvider<MessageSendService> messageSendServiceProvider;

    /**
     * 待办产生事件：向待办受派人派发站内信（及 Opt-in 外部消息），直达我的审批-待我审批并自动定位实例/任务。
     *
     * @param event 待办生成提交后事件
     */
    @EventListener
    public void onTaskCreated(TaskCreatedEvent event) {
        if (event == null) {
            return;
        }
        try {
            Long tenantId = WorkflowContextSupport.parseNonNegativeLong(event.getTenantId());
            Long assigneeId = WorkflowContextSupport.parsePositiveLong(event.getAssigneeId());
            if (tenantId == null || assigneeId == null) {
                return;
            }
            ProcessInstance instance = findInstanceQuietly(event.getTenantId(), event.getInstanceId());
            String instanceTitle = resolveInstanceTitle(instance, event.getInstanceId());
            String nodeName = StringUtils.hasText(event.getNodeName()) ? event.getNodeName().trim() : event.getNodeId();
            Long starterId = instance != null ? WorkflowContextSupport.parsePositiveLong(instance.getStarterId()) : null;

            String noticeTitle = "【待办审批】" + instanceTitle;
            String noticeContent = "您有一条新的审批待办（节点：" + (nodeName != null ? nodeName : "-") + "），请及时处理。";
            String bizUrl = "/ext/workflow/workbench?tab=todo&instanceId=" + event.getInstanceId()
                    + "&taskId=" + event.getTaskId();

            sendNoticeIfAvailable(tenantId, noticeTitle, noticeContent, List.of(assigneeId), bizUrl, starterId);

            String templateCode = resolveTemplateCode(t -> t.getTaskCreated());
            if (StringUtils.hasText(templateCode)) {
                Map<String, String> vars = new LinkedHashMap<>();
                vars.put("instanceId", String.valueOf(event.getInstanceId()));
                vars.put("taskId", String.valueOf(event.getTaskId()));
                vars.put("processKey", safeStr(event.getProcessKey()));
                vars.put("title", instanceTitle);
                vars.put("nodeName", safeStr(nodeName));
                sendMessageIfAvailable(tenantId, templateCode, List.of(assigneeId), vars,
                        "EXT_WORKFLOW_TASK", String.valueOf(event.getTaskId()));
            }
        } catch (Exception ex) {
            log.warn("处理工作流待办生成通知失败，已静默忽略以保障主流程不回滚: instanceId={}, taskId={}, err={}",
                    event.getInstanceId(), event.getTaskId(), ex.getMessage(), ex);
        }
    }

    /**
     * 抄送生成事件：向抄送接收人列表派发站内信（及 Opt-in 外部消息）。
     *
     * @param event 抄送生成提交后事件
     */
    @EventListener
    public void onCcCreated(CcCreatedEvent event) {
        if (event == null || CollectionUtils.isEmpty(event.getReceiverIds())) {
            return;
        }
        try {
            Long tenantId = WorkflowContextSupport.parseNonNegativeLong(event.getTenantId());
            List<Long> receiverUserIds = event.getReceiverIds().stream()
                    .map(WorkflowContextSupport::parsePositiveLong)
                    .filter(id -> id != null)
                    .distinct()
                    .toList();
            if (tenantId == null || receiverUserIds.isEmpty()) {
                return;
            }
            ProcessInstance instance = findInstanceQuietly(event.getTenantId(), event.getInstanceId());
            String instanceTitle = resolveInstanceTitle(instance, event.getInstanceId());
            Long starterId = instance != null ? WorkflowContextSupport.parsePositiveLong(instance.getStarterId()) : null;

            String noticeTitle = "【流程抄送】" + instanceTitle;
            String noticeContent = "收到一条流程抄送知会，请进入工作台查看详情。";
            String bizUrl = "/ext/workflow/workbench?tab=cc&instanceId=" + event.getInstanceId();

            sendNoticeIfAvailable(tenantId, noticeTitle, noticeContent, receiverUserIds, bizUrl, starterId);

            String templateCode = resolveTemplateCode(t -> t.getCcCreated());
            if (StringUtils.hasText(templateCode)) {
                Map<String, String> vars = new LinkedHashMap<>();
                vars.put("instanceId", String.valueOf(event.getInstanceId()));
                vars.put("processKey", safeStr(event.getProcessKey()));
                vars.put("title", instanceTitle);
                sendMessageIfAvailable(tenantId, templateCode, receiverUserIds, vars,
                        "EXT_WORKFLOW_CC", String.valueOf(event.getInstanceId()));
            }
        } catch (Exception ex) {
            log.warn("处理工作流抄送通知失败，已静默忽略: instanceId={}, err={}",
                    event.getInstanceId(), ex.getMessage(), ex);
        }
    }

    /**
     * 任务办理完成事件：仅当动作为 {@link WorkflowActionType#RETURN} 且实例转为 {@link ProcessInstanceStatus#RETURNED}
     * （退回至发起人节点）时通知原发起人修改并重提。
     *
     * @param event 任务完成提交后事件
     */
    @EventListener
    public void onTaskCompleted(TaskCompletedEvent event) {
        if (event == null || event.getActionType() != WorkflowActionType.RETURN) {
            return;
        }
        try {
            Long tenantId = WorkflowContextSupport.parseNonNegativeLong(event.getTenantId());
            if (tenantId == null || event.getInstanceId() == null) {
                return;
            }
            ProcessInstance instance = findInstanceQuietly(event.getTenantId(), event.getInstanceId());
            if (instance == null || instance.getStatus() != ProcessInstanceStatus.RETURNED) {
                return;
            }
            Long starterId = WorkflowContextSupport.parsePositiveLong(instance.getStarterId());
            if (starterId == null) {
                return;
            }
            String instanceTitle = resolveInstanceTitle(instance, event.getInstanceId());
            String nodeName = StringUtils.hasText(event.getNodeName()) ? event.getNodeName().trim() : event.getNodeId();

            String noticeTitle = "【流程退回】" + instanceTitle;
            String noticeContent = "您发起的审批单已由节点「" + (nodeName != null ? nodeName : "-")
                    + "」退回至发起节点，请修改后重新提交。";
            String bizUrl = "/ext/workflow/workbench?tab=started&instanceId=" + event.getInstanceId();

            sendNoticeIfAvailable(tenantId, noticeTitle, noticeContent, List.of(starterId), bizUrl, null);

            String templateCode = resolveTemplateCode(t -> t.getReturned());
            if (StringUtils.hasText(templateCode)) {
                Map<String, String> vars = new LinkedHashMap<>();
                vars.put("instanceId", String.valueOf(event.getInstanceId()));
                vars.put("processKey", safeStr(event.getProcessKey()));
                vars.put("title", instanceTitle);
                vars.put("nodeName", safeStr(nodeName));
                sendMessageIfAvailable(tenantId, templateCode, List.of(starterId), vars,
                        "EXT_WORKFLOW_RETURN", String.valueOf(event.getInstanceId()));
            }
        } catch (Exception ex) {
            log.warn("处理工作流退回通知失败，已静默忽略: instanceId={}, taskId={}, err={}",
                    event.getInstanceId(), event.getTaskId(), ex.getMessage(), ex);
        }
    }

    /**
     * 流程终态事件：按最终状态向原发起人发送审批结果通知（本人主动撤回 {@code WITHDRAWN} 免发）。
     *
     * @param event 流程完结提交后事件
     */
    @EventListener
    public void onProcessCompleted(ProcessCompletedEvent event) {
        if (event == null || event.getFinalStatus() == null
                || event.getFinalStatus() == ProcessInstanceStatus.WITHDRAWN) {
            return;
        }
        try {
            Long tenantId = WorkflowContextSupport.parseNonNegativeLong(event.getTenantId());
            if (tenantId == null || event.getInstanceId() == null) {
                return;
            }
            ProcessInstance instance = findInstanceQuietly(event.getTenantId(), event.getInstanceId());
            if (instance == null) {
                return;
            }
            Long starterId = WorkflowContextSupport.parsePositiveLong(instance.getStarterId());
            if (starterId == null) {
                return;
            }
            String instanceTitle = resolveInstanceTitle(instance, event.getInstanceId());
            String statusLabel = resolveCompletedStatusText(event.getFinalStatus());
            String noticeTitle = "【审批结果】" + instanceTitle + "（" + statusLabel + "）";
            String noticeContent = "您发起的审批流程状态已更新为「" + statusLabel + "」。";
            String bizUrl = "/ext/workflow/workbench?tab=started&instanceId=" + event.getInstanceId();

            sendNoticeIfAvailable(tenantId, noticeTitle, noticeContent, List.of(starterId), bizUrl, null);

            String templateCode = resolveTemplateCode(t -> t.getProcessCompleted());
            if (StringUtils.hasText(templateCode)) {
                Map<String, String> vars = new LinkedHashMap<>();
                vars.put("instanceId", String.valueOf(event.getInstanceId()));
                vars.put("processKey", safeStr(event.getProcessKey()));
                vars.put("title", instanceTitle);
                vars.put("finalStatus", event.getFinalStatus().name());
                vars.put("statusLabel", statusLabel);
                sendMessageIfAvailable(tenantId, templateCode, List.of(starterId), vars,
                        "EXT_WORKFLOW_INSTANCE", String.valueOf(event.getInstanceId()));
            }
        } catch (Exception ex) {
            log.warn("处理工作流终态通知失败，已静默忽略: instanceId={}, err={}",
                    event.getInstanceId(), ex.getMessage(), ex);
        }
    }

    /**
     * 响应用户批量删除领域事件：严格遵循不可变合规审计契约，绝不自动取消、删除或代办任何在途审批单，
     * 监控视图查询时通过 {@code assigneeInactive} 动态高亮受派人失效状态以引导管理员强制改派。
     *
     * @param event 用户逻辑删除事件
     */
    @EventListener
    public void onUserDeleted(UserDeletedEvent event) {
        if (event == null || CollectionUtils.isEmpty(event.getUserIds())) {
            return;
        }
        log.info("监听到租户用户删除事件（保留全部工作流在途审批链与历史审计，未做任何破坏性删改）: tenantId={}, deletedUserCount={}",
                event.getTenantId(), event.getUserIds().size());
    }

    private ProcessInstance findInstanceQuietly(String tenantIdStr, Long instanceId) {
        if (!StringUtils.hasText(tenantIdStr) || instanceId == null || instanceRepository == null) {
            return null;
        }
        return instanceRepository.findById(tenantIdStr.trim(), instanceId);
    }

    private void sendNoticeIfAvailable(
            Long tenantId,
            String title,
            String content,
            List<Long> targetUserIds,
            String bizUrl,
            Long publishUserId
    ) {
        if (!properties.getNotify().isNoticeEnabled() || CollectionUtils.isEmpty(targetUserIds)) {
            return;
        }
        NoticeSendService noticeSendService = noticeSendServiceProvider.getIfAvailable();
        if (noticeSendService == null || !noticeSendService.isAvailable()) {
            return;
        }
        NoticeSendCommand command = NoticeSendCommand.builder()
                .tenantId(tenantId)
                .title(title)
                .content(content)
                .noticeType("MESSAGE")
                .level("NORMAL")
                .targetType("USER")
                .targetIds(targetUserIds)
                .bizUrl(bizUrl)
                .publishTime(LocalDateTime.now(WorkflowContextSupport.SHANGHAI_ZONE))
                .publishUserId(publishUserId)
                .build();
        TenantContextHolder.runWithTenant(tenantId, () -> noticeSendService.sendNotice(command));
    }

    private void sendMessageIfAvailable(
            Long tenantId,
            String templateCode,
            List<Long> userIds,
            Map<String, String> variables,
            String bizType,
            String bizId
    ) {
        if (!StringUtils.hasText(templateCode) || CollectionUtils.isEmpty(userIds)) {
            return;
        }
        MessageSendService messageSendService = messageSendServiceProvider.getIfAvailable();
        if (messageSendService == null || messageSendService instanceof NoopMessageSendService) {
            return;
        }
        MessageSendCommand command = new MessageSendCommand(
                tenantId,
                templateCode.trim(),
                null,
                null,
                userIds,
                variables,
                bizType,
                bizId,
                null,
                null,
                false
        );
        messageSendService.sendAfterCommit(command);
    }

    private String resolveTemplateCode(
            java.util.function.Function<SolidExtWorkflowProperties.MessageTemplateCodes, String> getter
    ) {
        SolidExtWorkflowProperties.MessageTemplateCodes codes = properties.getNotify().getMessageTemplateCodes();
        if (codes == null) {
            return null;
        }
        String raw = getter.apply(codes);
        return StringUtils.hasText(raw) ? raw.trim() : null;
    }

    private static String resolveInstanceTitle(ProcessInstance instance, Long instanceId) {
        if (instance != null && StringUtils.hasText(instance.getTitle())) {
            return instance.getTitle().trim();
        }
        if (instance != null && StringUtils.hasText(instance.getProcessKey())) {
            return instance.getProcessKey().trim() + " #" + instanceId;
        }
        return "审批单 #" + instanceId;
    }

    private static String resolveCompletedStatusText(ProcessInstanceStatus status) {
        return switch (status) {
            case APPROVED -> "已通过";
            case REJECTED -> "已驳回";
            case TERMINATED -> "已被管理员终止";
            default -> status.getLabel();
        };
    }

    private static String safeStr(String value) {
        return value != null ? value.trim() : "";
    }
}
