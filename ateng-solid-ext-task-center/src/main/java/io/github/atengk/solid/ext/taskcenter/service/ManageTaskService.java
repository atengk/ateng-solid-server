package io.github.atengk.solid.ext.taskcenter.service;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import io.github.atengk.boot.core.context.TenantContextHolder;
import io.github.atengk.boot.core.exception.BusinessException;
import io.github.atengk.boot.core.model.PageResult;
import io.github.atengk.solid.common.spi.task.AsyncTaskFinishedEvent;
import io.github.atengk.solid.common.spi.task.AsyncTaskStatus;
import io.github.atengk.solid.common.spi.task.AsyncTaskType;
import io.github.atengk.solid.ext.taskcenter.engine.AsyncTaskExecutionEngine;
import io.github.atengk.solid.ext.taskcenter.engine.TaskCancelCoordinator;
import io.github.atengk.solid.ext.taskcenter.engine.TaskProgressSnapshot;
import io.github.atengk.solid.ext.taskcenter.engine.TaskProgressStore;
import io.github.atengk.solid.ext.taskcenter.entity.ExtAsyncTask;
import io.github.atengk.solid.ext.taskcenter.enums.ExtTaskCenterResultCode;
import io.github.atengk.solid.ext.taskcenter.mapper.ExtAsyncTaskMapper;
import io.github.atengk.solid.ext.taskcenter.request.ManageTaskPageQuery;
import io.github.atengk.solid.ext.taskcenter.support.TaskContextSupport;
import io.github.atengk.solid.ext.taskcenter.support.TaskOperatorContext;
import io.github.atengk.solid.ext.taskcenter.vo.TaskDetailVO;
import io.github.atengk.solid.ext.taskcenter.vo.TaskItemVO;
import lombok.RequiredArgsConstructor;
import org.springframework.util.StringUtils;

import java.time.Clock;
import java.time.LocalDateTime;
import java.util.Collections;
import java.util.List;
import java.util.Map;

/**
 * 全租户异步任务治理核心服务（{@code /admin/ext/task-center/manage/**}）。
 * <p>
 * 仅允许检索本租户脱敏任务台账与强制取消未决任务；物理不提供跨人下载他人导出或纠错产物能力，
 * 杜绝借助管理台权限绕过 {@code @DataScope} 数据隔离。
 * </p>
 *
 * @author Ateng
 * @since 2026-12-15
 */
@RequiredArgsConstructor
public class ManageTaskService {

    private static final String FORCE_CANCEL_PREFIX = "管理员强制取消";
    private static final List<String> ACTIVE_STATUSES = List.of(
            AsyncTaskStatus.PENDING.name(),
            AsyncTaskStatus.RUNNING.name()
    );

    private final ExtAsyncTaskMapper taskMapper;
    private final TaskProgressStore progressStore;
    private final TaskCancelCoordinator cancelCoordinator;
    private final AsyncTaskExecutionEngine executionEngine;
    private final TaskViewAssembler viewAssembler;
    private final Clock clock;

    /**
     * 分页查询当前工作租户全员脱敏任务列表（{@code canDownload} 恒为 {@code false}）。
     *
     * @param operator 当前治理管理员上下文
     * @param query    分页筛选参数
     * @return 标准分页视图
     */
    public PageResult<TaskItemVO> pageTenantTasks(TaskOperatorContext operator, ManageTaskPageQuery query) {
        ManageTaskPageQuery effectiveQuery = query != null ? query : new ManageTaskPageQuery();
        TaskContextSupport.assertValidTimeRange(effectiveQuery.getBeginTime(), effectiveQuery.getEndTime());
        long current = Math.max(1L, effectiveQuery.getCurrent());
        long size = Math.min(100L, Math.max(1L, effectiveQuery.getSize()));

        LambdaQueryWrapper<ExtAsyncTask> wrapper = Wrappers.<ExtAsyncTask>lambdaQuery()
                .select(
                        ExtAsyncTask::getId, ExtAsyncTask::getTenantId, ExtAsyncTask::getRerunFromTaskId,
                        ExtAsyncTask::getTaskCode, ExtAsyncTask::getTaskName, ExtAsyncTask::getTaskType,
                        ExtAsyncTask::getCommitMode, ExtAsyncTask::getStatus, ExtAsyncTask::getProgress,
                        ExtAsyncTask::getStageMessage, ExtAsyncTask::getTotalCount, ExtAsyncTask::getProcessedCount,
                        ExtAsyncTask::getSuccessCount, ExtAsyncTask::getFailCount, ExtAsyncTask::getErrorCode,
                        ExtAsyncTask::getErrorMessage, ExtAsyncTask::getOperatorUserId, ExtAsyncTask::getOperatorUsername,
                        ExtAsyncTask::getParamsDisplayJson, ExtAsyncTask::getSourceFilename, ExtAsyncTask::getSourceFileSize,
                        ExtAsyncTask::getArtifactObjectKey, ExtAsyncTask::getArtifactFilename,
                        ExtAsyncTask::getArtifactFileSize, ExtAsyncTask::getArtifactExpireTime,
                        ExtAsyncTask::getArtifactCleaned, ExtAsyncTask::getStartedAt,
                        ExtAsyncTask::getFinishedAt, ExtAsyncTask::getCreateTime
                )
                .eq(ExtAsyncTask::getTenantId, operator.effectiveTenantId())
                .eq(StringUtils.hasText(effectiveQuery.getTaskCode()),
                        ExtAsyncTask::getTaskCode, TaskContextSupport.trimToNull(effectiveQuery.getTaskCode()))
                .eq(StringUtils.hasText(effectiveQuery.getTaskType()),
                        ExtAsyncTask::getTaskType, TaskContextSupport.trimUpperToNull(effectiveQuery.getTaskType()))
                .eq(StringUtils.hasText(effectiveQuery.getStatus()),
                        ExtAsyncTask::getStatus, TaskContextSupport.trimUpperToNull(effectiveQuery.getStatus()))
                .ge(effectiveQuery.getBeginTime() != null, ExtAsyncTask::getCreateTime, effectiveQuery.getBeginTime())
                .le(effectiveQuery.getEndTime() != null, ExtAsyncTask::getCreateTime, effectiveQuery.getEndTime())
                .orderByDesc(ExtAsyncTask::getCreateTime)
                .orderByDesc(ExtAsyncTask::getId);

        String operatorUsername = TaskContextSupport.trimToNull(effectiveQuery.getOperatorUsername());
        if (operatorUsername != null) {
            TaskContextSupport.applyContainsLike(wrapper, ExtAsyncTask::getOperatorUsername, operatorUsername);
        }

        Page<ExtAsyncTask> page = TenantContextHolder.runWithTenant(
                operator.effectiveTenantId(),
                () -> taskMapper.selectPage(new Page<>(current, size), wrapper)
        );
        List<ExtAsyncTask> records = page != null && page.getRecords() != null ? page.getRecords() : Collections.emptyList();
        Map<Long, TaskProgressSnapshot> hotProgressMap = loadHotProgressForActiveTasks(records);
        return TaskContextSupport.toPageResult(
                page,
                entity -> viewAssembler.toItemVO(entity, hotProgressMap.get(entity.getId()), false)
        );
    }

    /**
     * 查看当前工作租户任意任务脱敏详情（{@code canDownload = false}、{@code canRerun = false}、零 {@code paramsJson}）。
     *
     * @param operator 当前治理管理员上下文
     * @param taskId   任务主键
     * @return 脱敏任务详情视图
     */
    public TaskDetailVO getTenantTaskDetail(TaskOperatorContext operator, Long taskId) {
        ExtAsyncTask task = requireTenantTask(operator, taskId);
        TaskProgressSnapshot snapshot = isActiveStatus(task.getStatus()) ? progressStore.get(taskId) : null;
        return viewAssembler.toDetailVO(task, snapshot, false);
    }

    /**
     * 在当前工作租户内带可选原因 CAS 强制取消他人或本人未决任务并跨实例唤醒中断。
     *
     * @param operator 当前治理管理员上下文
     * @param taskId   任务主键
     * @param reason   可选强制取消原因
     */
    public void forceCancelTask(TaskOperatorContext operator, Long taskId, String reason) {
        ExtAsyncTask task = requireTenantTask(operator, taskId);
        if (!isActiveStatus(task.getStatus())) {
            throw new BusinessException(ExtTaskCenterResultCode.TASK_STATUS_CONFLICT, "任务已处于终态，无法强制取消");
        }

        String sanitizedReason = TaskContextSupport.truncateSingleLine(reason, 255);
        String errorMessage = sanitizedReason != null
                ? FORCE_CANCEL_PREFIX + ": " + sanitizedReason
                : FORCE_CANCEL_PREFIX;

        LocalDateTime now = LocalDateTime.now(clock.withZone(TaskContextSupport.SHANGHAI_ZONE));
        boolean wasPending = AsyncTaskStatus.PENDING.name().equals(task.getStatus());
        boolean sourceCleaned = wasPending && executionEngine.deleteSourceObjectQuietly(task.getSourceObjectKey());

        int updated = TenantContextHolder.runWithTenant(operator.effectiveTenantId(), () -> taskMapper.update(
                null,
                Wrappers.<ExtAsyncTask>lambdaUpdate()
                        .eq(ExtAsyncTask::getId, taskId)
                        .eq(ExtAsyncTask::getTenantId, operator.effectiveTenantId())
                        .in(ExtAsyncTask::getStatus, ACTIVE_STATUSES)
                        .set(ExtAsyncTask::getStatus, AsyncTaskStatus.CANCELLED.name())
                        .set(ExtAsyncTask::getErrorMessage, TaskContextSupport.truncateSingleLine(errorMessage, 500))
                        .set(ExtAsyncTask::getStageMessage, FORCE_CANCEL_PREFIX)
                        .set(ExtAsyncTask::getSourceCleaned, sourceCleaned ? 1 : (Integer.valueOf(1).equals(task.getSourceCleaned()) ? 1 : 0))
                        .set(ExtAsyncTask::getLeaseExpireTime, null)
                        .set(ExtAsyncTask::getFinishedAt, now)
                        .set(ExtAsyncTask::getUpdateTime, now)
        ));
        if (updated <= 0) {
            throw new BusinessException(ExtTaskCenterResultCode.TASK_STATUS_CONFLICT, "任务状态已变更，无法强制取消");
        }
        progressStore.evict(taskId);
        cancelCoordinator.broadcastCancel(taskId);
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
                .hasArtifact(StringUtils.hasText(task.getArtifactObjectKey()))
                .errorMessage(errorMessage)
                .finishedAt(now)
                .build());
    }

    private ExtAsyncTask requireTenantTask(TaskOperatorContext operator, Long taskId) {
        if (taskId == null || taskId <= 0L) {
            throw new BusinessException(ExtTaskCenterResultCode.TASK_NOT_FOUND);
        }
        ExtAsyncTask task = TenantContextHolder.runWithTenant(
                operator.effectiveTenantId(),
                () -> taskMapper.selectOne(
                        Wrappers.<ExtAsyncTask>lambdaQuery()
                                .eq(ExtAsyncTask::getId, taskId)
                                .eq(ExtAsyncTask::getTenantId, operator.effectiveTenantId())
                )
        );
        if (task == null) {
            throw new BusinessException(ExtTaskCenterResultCode.TASK_NOT_FOUND);
        }
        return task;
    }

    private Map<Long, TaskProgressSnapshot> loadHotProgressForActiveTasks(List<ExtAsyncTask> rows) {
        if (rows == null || rows.isEmpty()) {
            return Collections.emptyMap();
        }
        List<Long> activeIds = rows.stream()
                .filter(row -> isActiveStatus(row.getStatus()))
                .map(ExtAsyncTask::getId)
                .toList();
        if (activeIds.isEmpty()) {
            return Collections.emptyMap();
        }
        return progressStore.getBatch(activeIds);
    }

    private static boolean isActiveStatus(String rawStatus) {
        return AsyncTaskStatus.PENDING.name().equals(rawStatus)
                || AsyncTaskStatus.RUNNING.name().equals(rawStatus);
    }
}
