package io.github.atengk.solid.ext.taskcenter.listener;

import io.github.atengk.boot.core.context.TenantContextHolder;
import io.github.atengk.solid.common.spi.notice.NoticeSendCommand;
import io.github.atengk.solid.common.spi.notice.NoticeSendService;
import io.github.atengk.solid.common.spi.task.AsyncTaskFinishedEvent;
import io.github.atengk.solid.common.spi.task.AsyncTaskStatus;
import io.github.atengk.solid.ext.taskcenter.properties.SolidExtTaskCenterProperties;
import io.github.atengk.solid.ext.taskcenter.support.TaskContextSupport;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.context.event.EventListener;
import org.springframework.util.StringUtils;

import java.util.List;

/**
 * 异步任务终态站内信通知桥接监听器。
 * <p>
 * 仅消费 {@code ateng-solid-common} 的 {@link NoticeSendService} SPI（零跨扩展编译耦合）：
 * 当 {@code ateng.solid.ext.task-center.notify-enabled=true} 且通知中心可用时，
 * 仅对 {@link AsyncTaskStatus#SUCCESS}、{@link AsyncTaskStatus#PARTIAL_SUCCESS} 与 {@link AsyncTaskStatus#FAILED}
 * 终态向提交人归属租户（{@link AsyncTaskFinishedEvent#resolveEffectiveOwnerTenantId()}）发送立即站内信
 * （明确跳过 {@link AsyncTaskStatus#CANCELLED} 以防自取消及删人场景制造噪音）；
 * 全链路严格隔离异常仅记录告警，绝不干扰或回滚任务终态。
 * </p>
 *
 * @author Ateng
 * @since 2026-12-30
 */
@Slf4j
@RequiredArgsConstructor
public class TaskNoticeBridgeListener {

    private static final String NOTICE_TYPE_MESSAGE = "MESSAGE";
    private static final String LEVEL_NORMAL = "NORMAL";
    private static final String LEVEL_IMPORTANT = "IMPORTANT";
    private static final String TARGET_TYPE_USER = "USER";
    private static final String SYSTEM_PUBLISHER_NAME = "SYSTEM";
    private static final int MAX_TITLE_LENGTH = 200;
    private static final int MAX_CONTENT_LENGTH = 1000;

    private final SolidExtTaskCenterProperties properties;
    private final ObjectProvider<NoticeSendService> noticeSendServiceProvider;

    /**
     * 监听异步任务终态事件并按策略桥接投递站内信（支持超管跨租户观察态回流归属租户收件箱）。
     *
     * @param event 异步任务终态领域事件
     */
    @EventListener
    public void onTaskFinished(AsyncTaskFinishedEvent event) {
        if (event == null || !properties.isNotifyEnabled()) {
            return;
        }
        AsyncTaskStatus finalStatus = event.getFinalStatus();
        if (finalStatus == null || !isNotifiableStatus(finalStatus)) {
            return;
        }
        Long taskId = event.getTaskId();
        Long operatorUserId = event.getOperatorUserId();
        Long ownerTenantId = event.resolveEffectiveOwnerTenantId();
        if (taskId == null || taskId <= 0L || operatorUserId == null || operatorUserId <= 0L || ownerTenantId == null) {
            return;
        }

        NoticeSendService noticeSendService = noticeSendServiceProvider != null
                ? noticeSendServiceProvider.getIfAvailable()
                : null;
        if (noticeSendService == null || !noticeSendService.isAvailable()) {
            return;
        }

        NoticeSendCommand command = buildNoticeCommand(event, ownerTenantId, finalStatus);
        try {
            TenantContextHolder.runWithTenant(ownerTenantId, () -> noticeSendService.sendNotice(command));
        } catch (Exception ex) {
            log.warn("异步任务终态站内信桥接发送失败（已忽略，不影响任务终态）: taskId={}, ownerTenantId={}, status={}, error={}",
                    taskId, ownerTenantId, finalStatus, ex.getMessage(), ex);
        }
    }

    private static boolean isNotifiableStatus(AsyncTaskStatus status) {
        return status == AsyncTaskStatus.SUCCESS
                || status == AsyncTaskStatus.PARTIAL_SUCCESS
                || status == AsyncTaskStatus.FAILED;
    }

    private static NoticeSendCommand buildNoticeCommand(
            AsyncTaskFinishedEvent event,
            Long ownerTenantId,
            AsyncTaskStatus finalStatus
    ) {
        String displayName = StringUtils.hasText(event.getTaskName())
                ? event.getTaskName().trim()
                : (StringUtils.hasText(event.getTaskCode()) ? event.getTaskCode().trim() : "异步任务#" + event.getTaskId());
        String titlePrefix = switch (finalStatus) {
            case SUCCESS -> "异步任务已完成：";
            case PARTIAL_SUCCESS -> "异步任务部分成功：";
            case FAILED -> "异步任务执行失败：";
            default -> "异步任务状态更新：";
        };
        String title = TaskContextSupport.truncateSingleLine(titlePrefix + displayName, MAX_TITLE_LENGTH);
        String content = buildNoticeContent(event, displayName, finalStatus);
        String level = finalStatus == AsyncTaskStatus.FAILED ? LEVEL_IMPORTANT : LEVEL_NORMAL;

        return NoticeSendCommand.builder()
                .tenantId(ownerTenantId)
                .title(title)
                .content(content)
                .noticeType(NOTICE_TYPE_MESSAGE)
                .level(level)
                .targetType(TARGET_TYPE_USER)
                .targetIds(List.of(event.getOperatorUserId()))
                .bizUrl("/ext/task-center?taskId=" + event.getTaskId())
                .publishTime(null)
                .publishUserId(0L)
                .publishUserName(SYSTEM_PUBLISHER_NAME)
                .build();
    }

    private static String buildNoticeContent(
            AsyncTaskFinishedEvent event,
            String displayName,
            AsyncTaskStatus finalStatus
    ) {
        StringBuilder sb = new StringBuilder();
        sb.append("任务「").append(displayName).append("」");
        switch (finalStatus) {
            case SUCCESS -> sb.append("已执行完成");
            case PARTIAL_SUCCESS -> sb.append("已部分执行成功");
            case FAILED -> sb.append("执行失败");
            default -> sb.append("已结束");
        }
        if (event.getTotalCount() > 0L || event.getSuccessCount() > 0L || event.getFailCount() > 0L) {
            sb.append("（总计 ").append(event.getTotalCount())
                    .append(" 条，成功 ").append(event.getSuccessCount())
                    .append(" 条，失败 ").append(event.getFailCount()).append(" 条）");
        }
        if (finalStatus == AsyncTaskStatus.FAILED && StringUtils.hasText(event.getErrorMessage())) {
            sb.append("。原因：").append(TaskContextSupport.truncateSingleLine(event.getErrorMessage(), 300));
        } else if (event.isHasArtifact()) {
            sb.append("，结果文件已生成，可前往任务中心下载查看。");
        } else {
            sb.append("，请前往任务中心查看详情。");
        }
        return TaskContextSupport.truncateSingleLine(sb.toString(), MAX_CONTENT_LENGTH);
    }
}
