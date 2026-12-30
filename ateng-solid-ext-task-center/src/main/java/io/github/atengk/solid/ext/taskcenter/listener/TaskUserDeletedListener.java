package io.github.atengk.solid.ext.taskcenter.listener;

import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import io.github.atengk.boot.core.context.TenantContextHolder;
import io.github.atengk.solid.common.event.UserDeletedEvent;
import io.github.atengk.solid.common.spi.task.AsyncTaskFinishedEvent;
import io.github.atengk.solid.common.spi.task.AsyncTaskStatus;
import io.github.atengk.solid.common.spi.task.AsyncTaskType;
import io.github.atengk.solid.ext.taskcenter.engine.AsyncTaskExecutionEngine;
import io.github.atengk.solid.ext.taskcenter.engine.TaskCancelCoordinator;
import io.github.atengk.solid.ext.taskcenter.engine.TaskProgressStore;
import io.github.atengk.solid.ext.taskcenter.entity.ExtAsyncTask;
import io.github.atengk.solid.ext.taskcenter.mapper.ExtAsyncTaskMapper;
import io.github.atengk.solid.ext.taskcenter.support.TaskContextSupport;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.context.event.EventListener;

import java.time.Clock;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Objects;

/**
 * 系统用户批量逻辑删除事件监听者：自动取消被删除用户在对应工作租户下全部未决（{@code PENDING} / {@code RUNNING}）
 * 异步任务并广播跨节点中断信号，同时保留已完成历史台账以维持审计可追溯性。
 *
 * @author Ateng
 * @since 2026-12-15
 */
@Slf4j
@RequiredArgsConstructor
public class TaskUserDeletedListener {

    private static final String USER_DELETED_ERROR_MESSAGE = "提交用户已删除，任务自动取消";
    private static final List<String> ACTIVE_STATUSES = List.of(
            AsyncTaskStatus.PENDING.name(),
            AsyncTaskStatus.RUNNING.name()
    );

    private final ExtAsyncTaskMapper taskMapper;
    private final TaskCancelCoordinator cancelCoordinator;
    private final TaskProgressStore progressStore;
    private final AsyncTaskExecutionEngine executionEngine;
    private final Clock clock;

    /**
     * 响应 {@link UserDeletedEvent} 自动取消被删用户未决异步任务。
     *
     * @param event 用户批量逻辑删除领域事件
     */
    @EventListener
    public void onUserDeleted(UserDeletedEvent event) {
        if (event == null || event.getTenantId() == null
                || event.getUserIds() == null || event.getUserIds().isEmpty()) {
            return;
        }
        List<Long> validUserIds = event.getUserIds().stream()
                .filter(Objects::nonNull)
                .distinct()
                .toList();
        if (validUserIds.isEmpty()) {
            return;
        }
        Long tenantId = event.getTenantId();
        LocalDateTime now = LocalDateTime.now(clock.withZone(TaskContextSupport.SHANGHAI_ZONE));

        TenantContextHolder.runWithoutTenant(() -> {
            List<ExtAsyncTask> activeTasks = taskMapper.selectList(
                    Wrappers.<ExtAsyncTask>lambdaQuery()
                            .eq(ExtAsyncTask::getTenantId, tenantId)
                            .in(ExtAsyncTask::getOperatorUserId, validUserIds)
                            .in(ExtAsyncTask::getStatus, ACTIVE_STATUSES)
            );
            if (activeTasks == null || activeTasks.isEmpty()) {
                return;
            }
            for (ExtAsyncTask task : activeTasks) {
                boolean wasPending = AsyncTaskStatus.PENDING.name().equals(task.getStatus());
                boolean sourceCleaned = wasPending && executionEngine.deleteSourceObjectQuietly(task.getSourceObjectKey());
                int affected = taskMapper.update(
                        null,
                        Wrappers.<ExtAsyncTask>lambdaUpdate()
                                .eq(ExtAsyncTask::getId, task.getId())
                                .eq(ExtAsyncTask::getTenantId, tenantId)
                                .in(ExtAsyncTask::getStatus, ACTIVE_STATUSES)
                                .set(ExtAsyncTask::getStatus, AsyncTaskStatus.CANCELLED.name())
                                .set(ExtAsyncTask::getErrorMessage, USER_DELETED_ERROR_MESSAGE)
                                .set(ExtAsyncTask::getStageMessage, USER_DELETED_ERROR_MESSAGE)
                                .set(ExtAsyncTask::getSourceCleaned, sourceCleaned ? 1 : (task.getSourceCleaned() != null ? task.getSourceCleaned() : 0))
                                .set(ExtAsyncTask::getLeaseExpireTime, null)
                                .set(ExtAsyncTask::getFinishedAt, now)
                                .set(ExtAsyncTask::getUpdateTime, now)
                );
                if (affected > 0) {
                    progressStore.evict(task.getId());
                    cancelCoordinator.broadcastCancel(task.getId());
                    executionEngine.publishFinishedEventSafely(AsyncTaskFinishedEvent.builder()
                            .tenantId(task.getTenantId())
                            .operatorOwnerTenantId(task.getOperatorOwnerTenantId())
                            .traceId(task.getTraceId())
                            .taskId(task.getId())
                            .operatorUserId(task.getOperatorUserId())
                            .taskCode(task.getTaskCode())
                            .taskName(task.getTaskName())
                            .taskType(AsyncTaskType.valueOf(task.getTaskType()))
                            .finalStatus(AsyncTaskStatus.CANCELLED)
                            .totalCount(task.getTotalCount() != null ? task.getTotalCount() : 0L)
                            .successCount(task.getSuccessCount() != null ? task.getSuccessCount() : 0L)
                            .failCount(task.getFailCount() != null ? task.getFailCount() : 0L)
                            .hasArtifact(false)
                            .errorMessage(USER_DELETED_ERROR_MESSAGE)
                            .finishedAt(now)
                            .build());
                }
            }
        });
    }
}
