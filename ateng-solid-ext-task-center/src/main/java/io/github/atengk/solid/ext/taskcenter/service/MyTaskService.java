package io.github.atengk.solid.ext.taskcenter.service;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.github.atengk.boot.core.context.TenantContextHolder;
import io.github.atengk.boot.core.exception.BusinessException;
import io.github.atengk.boot.core.model.PageResult;
import io.github.atengk.boot.storage.exception.StorageException;
import io.github.atengk.boot.storage.model.PresignedDownloadRequest;
import io.github.atengk.boot.storage.model.PresignedUrl;
import io.github.atengk.boot.storage.template.StorageOperations;
import io.github.atengk.solid.common.spi.task.AsyncTaskFinishedEvent;
import io.github.atengk.solid.common.spi.task.AsyncTaskStatus;
import io.github.atengk.solid.common.spi.task.AsyncTaskSubmitCommand;
import io.github.atengk.solid.common.spi.task.AsyncTaskType;
import io.github.atengk.solid.common.spi.task.SolidAsyncTaskHandler;
import io.github.atengk.solid.ext.taskcenter.engine.AsyncTaskExecutionEngine;
import io.github.atengk.solid.ext.taskcenter.engine.TaskCancelCoordinator;
import io.github.atengk.solid.ext.taskcenter.engine.TaskHandlerRegistry;
import io.github.atengk.solid.ext.taskcenter.engine.TaskProgressSnapshot;
import io.github.atengk.solid.ext.taskcenter.engine.TaskProgressStore;
import io.github.atengk.solid.ext.taskcenter.entity.ExtAsyncTask;
import io.github.atengk.solid.ext.taskcenter.enums.ExtTaskCenterResultCode;
import io.github.atengk.solid.ext.taskcenter.mapper.ExtAsyncTaskMapper;
import io.github.atengk.solid.ext.taskcenter.properties.SolidExtTaskCenterProperties;
import io.github.atengk.solid.ext.taskcenter.request.MyTaskPageQuery;
import io.github.atengk.solid.ext.taskcenter.request.TaskCreateRequest;
import io.github.atengk.solid.ext.taskcenter.support.TaskContextSupport;
import io.github.atengk.solid.ext.taskcenter.support.TaskObjectKeySupport;
import io.github.atengk.solid.ext.taskcenter.support.TaskOperatorContext;
import io.github.atengk.solid.ext.taskcenter.vo.TaskCreateVO;
import io.github.atengk.solid.ext.taskcenter.vo.TaskDetailVO;
import io.github.atengk.solid.ext.taskcenter.vo.TaskDownloadUrlVO;
import io.github.atengk.solid.ext.taskcenter.vo.TaskHandlerMetaVO;
import io.github.atengk.solid.ext.taskcenter.vo.TaskItemVO;
import io.github.atengk.solid.ext.taskcenter.vo.TaskRecentOverviewVO;
import io.github.atengk.solid.system.api.dto.ActorExecutionCheckDTO;
import io.github.atengk.solid.system.api.service.RemotePermissionService;
import lombok.RequiredArgsConstructor;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.util.StringUtils;

import java.time.Clock;
import java.time.Instant;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;

/**
 * 个人异步任务自服务核心业务服务（{@code /admin/ext/task-center/my/**}），
 * 强制锁定当前工作租户与本人身份，闭环支持任务提交、近期抽屉、取消、短链下载与只读不可变重跑。
 *
 * @author Ateng
 * @since 2026-12-15
 */
@RequiredArgsConstructor
public class MyTaskService {

    private static final int MAX_RECENT_LIMIT = 20;
    private static final List<String> ACTIVE_STATUSES = List.of(
            AsyncTaskStatus.PENDING.name(),
            AsyncTaskStatus.RUNNING.name()
    );
    private static final List<String> TERMINAL_STATUSES = List.of(
            AsyncTaskStatus.SUCCESS.name(),
            AsyncTaskStatus.PARTIAL_SUCCESS.name(),
            AsyncTaskStatus.FAILED.name(),
            AsyncTaskStatus.CANCELLED.name()
    );

    private final ExtAsyncTaskMapper taskMapper;
    private final TaskHandlerRegistry handlerRegistry;
    private final SolidExtTaskCenterProperties properties;
    private final TaskUploadService taskUploadService;
    private final DefaultSolidAsyncTaskSubmitter taskSubmitter;
    private final TaskProgressStore progressStore;
    private final TaskCancelCoordinator cancelCoordinator;
    private final AsyncTaskExecutionEngine executionEngine;
    private final TaskViewAssembler viewAssembler;
    private final ObjectProvider<RemotePermissionService> remotePermissionServiceProvider;
    private final ObjectProvider<StorageOperations> storageOperationsProvider;
    private final ObjectMapper objectMapper;
    private final Clock clock;

    /**
     * 列出当前登录用户在当前工作租户下具备发起权限的异步任务处理器元数据列表。
     *
     * @param operator 当前操作人上下文
     * @return 有权使用的处理器元数据列表
     */
    public List<TaskHandlerMetaVO> listPermittedHandlers(TaskOperatorContext operator) {
        List<SolidAsyncTaskHandler> allHandlers = handlerRegistry.listAll();
        if (allHandlers.isEmpty()) {
            return Collections.emptyList();
        }
        List<TaskHandlerMetaVO> permitted = new ArrayList<>(allHandlers.size());
        for (SolidAsyncTaskHandler handler : allHandlers) {
            if (hasPermission(operator, handler.getRequiredPermission())) {
                permitted.add(viewAssembler.toHandlerMetaVO(handler));
            }
        }
        return permitted.isEmpty() ? Collections.emptyList() : Collections.unmodifiableList(permitted);
    }

    /**
     * 提交新异步任务（导入任务在此处一步原子消费 {@code uploadToken} 并执行四步安全闸）。
     *
     * @param operator 当前操作人上下文
     * @param request  任务创建请求
     * @return 任务提交回执
     */
    public TaskCreateVO createTask(TaskOperatorContext operator, TaskCreateRequest request) {
        // 1. 校验处理器支持与发起人实时业务权限
        SolidAsyncTaskHandler handler = handlerRegistry.getRequired(request != null ? request.getTaskCode() : null);
        assertPermission(operator, handler.getRequiredPermission());

        String rawParamsJson = serializeParamsMap(request != null ? request.getParams() : null);
        // 前置校验业务参数，防止参数不合法时误消费并销毁用户刚上传的文件
        handler.normalizeAndValidateParams(rawParamsJson);

        String uploadToken = request != null ? TaskContextSupport.trimToNull(request.getUploadToken()) : null;
        if (handler.isSourceFileRequired() && !StringUtils.hasText(uploadToken)) {
            throw new BusinessException(
                    ExtTaskCenterResultCode.TASK_PARAMS_INVALID, "导入类任务提交时必须传入 uploadToken");
        }
        if (!handler.isSourceFileRequired() && StringUtils.hasText(uploadToken)) {
            throw new BusinessException(
                    ExtTaskCenterResultCode.TASK_PARAMS_INVALID, "当前异步任务类型不接受上传源文件");
        }

        // 2. 若要求源文件，执行一步原子消费安全闸并获取核验后的对象键
        TaskUploadService.ConsumedSourceFile consumedSource = handler.isSourceFileRequired()
                ? taskUploadService.consumeForTaskSubmission(operator, handler, uploadToken)
                : null;

        try {
            // 3. 委派统一提交通道完成并发配额锁校验、密文落库与事务提交后派发
            AsyncTaskSubmitCommand command = new AsyncTaskSubmitCommand(
                    operator.effectiveTenantId(),
                    operator.userId(),
                    operator.username(),
                    operator.ownerTenantId(),
                    operator.superAdmin(),
                    handler.getTaskCode(),
                    request != null ? request.getTaskName() : null,
                    rawParamsJson,
                    consumedSource != null ? consumedSource.objectKey() : null,
                    consumedSource != null ? consumedSource.filename() : null,
                    consumedSource != null ? consumedSource.fileSize() : 0L
            );
            Long taskId = taskSubmitter.submit(command);
            return TaskCreateVO.builder()
                    .taskId(taskId)
                    .taskCode(handler.getTaskCode())
                    .status(AsyncTaskStatus.PENDING.name())
                    .message("异步任务已提交排队处理")
                    .build();
        } catch (RuntimeException ex) {
            if (consumedSource != null) {
                taskUploadService.deleteSourceObjectQuietly(consumedSource.objectKey());
            }
            throw ex;
        }
    }

    /**
     * 分页查询当前用户本人在当前工作租户下的异步任务列表（仅返回轻量脱敏视图）。
     *
     * @param operator 当前操作人上下文
     * @param query    分页筛选参数
     * @return 标准分页结果
     */
    public PageResult<TaskItemVO> pageMyTasks(TaskOperatorContext operator, MyTaskPageQuery query) {
        MyTaskPageQuery effectiveQuery = query != null ? query : new MyTaskPageQuery();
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
                .eq(ExtAsyncTask::getOperatorUserId, operator.userId())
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

        String keyword = TaskContextSupport.trimToNull(effectiveQuery.getKeyword());
        if (keyword != null) {
            wrapper.and(w -> {
                TaskContextSupport.applyContainsLike(w, ExtAsyncTask::getTaskName, keyword);
                w.or();
                TaskContextSupport.applyContainsLike(w, ExtAsyncTask::getSourceFilename, keyword);
            });
        }

        Page<ExtAsyncTask> page = TenantContextHolder.runWithTenant(
                operator.effectiveTenantId(),
                () -> taskMapper.selectPage(new Page<>(current, size), wrapper)
        );
        List<ExtAsyncTask> records = page != null && page.getRecords() != null ? page.getRecords() : Collections.emptyList();
        Map<Long, TaskProgressSnapshot> hotProgressMap = loadHotProgressForActiveTasks(records);
        return TaskContextSupport.toPageResult(
                page,
                entity -> viewAssembler.toItemVO(entity, hotProgressMap.get(entity.getId()), true)
        );
    }

    /**
     * 获取顶栏轻量抽屉近期个人任务概览（进行中优先 + 创建时间倒序，默认最多 20 条）。
     *
     * @param operator 当前操作人上下文
     * @param limit    返回条目上限（自动夹逼至 {@code [1, 20]}）
     * @return 近期个人任务概览
     */
    public TaskRecentOverviewVO recentMyTasks(TaskOperatorContext operator, Integer limit) {
        int safeLimit = limit == null ? MAX_RECENT_LIMIT : Math.min(MAX_RECENT_LIMIT, Math.max(1, limit));
        Long tenantId = operator.effectiveTenantId();
        Long userId = operator.userId();

        return TenantContextHolder.runWithTenant(tenantId, () -> {
            long runningCount = safeCount(taskMapper.selectCount(
                    Wrappers.<ExtAsyncTask>lambdaQuery()
                            .eq(ExtAsyncTask::getTenantId, tenantId)
                            .eq(ExtAsyncTask::getOperatorUserId, userId)
                            .in(ExtAsyncTask::getStatus, ACTIVE_STATUSES)
            ));

            Page<ExtAsyncTask> activePage = taskMapper.selectPage(
                    new Page<>(1, safeLimit, false),
                    buildRecentQuery(tenantId, userId, ACTIVE_STATUSES)
            );
            List<ExtAsyncTask> combined = new ArrayList<>(safeLimit);
            if (activePage != null && activePage.getRecords() != null) {
                combined.addAll(activePage.getRecords());
            }
            if (combined.size() < safeLimit) {
                Page<ExtAsyncTask> terminalPage = taskMapper.selectPage(
                        new Page<>(1, safeLimit - combined.size(), false),
                        buildRecentQuery(tenantId, userId, TERMINAL_STATUSES)
                );
                if (terminalPage != null && terminalPage.getRecords() != null) {
                    combined.addAll(terminalPage.getRecords());
                }
            }
            Map<Long, TaskProgressSnapshot> hotMap = loadHotProgressForActiveTasks(combined);
            List<TaskItemVO> items = combined.stream()
                    .map(row -> viewAssembler.toItemVO(row, hotMap.get(row.getId()), true))
                    .toList();
            return TaskRecentOverviewVO.builder()
                    .runningCount(runningCount)
                    .items(items)
                    .build();
        });
    }

    /**
     * 获取当前用户本人的单条任务详情（越权返回 {@code 119001}，严禁输出 {@code paramsJson}）。
     *
     * @param operator 当前操作人上下文
     * @param taskId   任务主键
     * @return 脱敏任务详情视图
     */
    public TaskDetailVO getMyTaskDetail(TaskOperatorContext operator, Long taskId) {
        ExtAsyncTask task = requireOwnedTask(operator, taskId);
        TaskProgressSnapshot snapshot = isActiveStatus(task.getStatus()) ? progressStore.get(taskId) : null;
        return viewAssembler.toDetailVO(task, snapshot, true);
    }

    /**
     * 本人取消未决（{@code PENDING}/{@code RUNNING}）异步任务，触发 DB CAS、Redis 短标记与跨实例广播中断。
     *
     * @param operator 当前操作人上下文
     * @param taskId   任务主键
     */
    public void cancelMyTask(TaskOperatorContext operator, Long taskId) {
        ExtAsyncTask task = requireOwnedTask(operator, taskId);
        if (!isActiveStatus(task.getStatus())) {
            throw new BusinessException(ExtTaskCenterResultCode.TASK_STATUS_CONFLICT, "任务已进入终态，无法取消");
        }

        LocalDateTime now = LocalDateTime.now(clock.withZone(TaskContextSupport.SHANGHAI_ZONE));
        String errorMessage = "用户主动取消任务";
        boolean wasPending = AsyncTaskStatus.PENDING.name().equals(task.getStatus());
        boolean sourceCleaned = wasPending && executionEngine.deleteSourceObjectQuietly(task.getSourceObjectKey());

        int updated = TenantContextHolder.runWithTenant(operator.effectiveTenantId(), () -> taskMapper.update(
                null,
                Wrappers.<ExtAsyncTask>lambdaUpdate()
                        .eq(ExtAsyncTask::getId, taskId)
                        .eq(ExtAsyncTask::getTenantId, operator.effectiveTenantId())
                        .eq(ExtAsyncTask::getOperatorUserId, operator.userId())
                        .in(ExtAsyncTask::getStatus, ACTIVE_STATUSES)
                        .set(ExtAsyncTask::getStatus, AsyncTaskStatus.CANCELLED.name())
                        .set(ExtAsyncTask::getErrorMessage, errorMessage)
                        .set(ExtAsyncTask::getStageMessage, "任务已取消")
                        .set(ExtAsyncTask::getSourceCleaned, sourceCleaned ? 1 : safeIntZeroOne(task.getSourceCleaned()))
                        .set(ExtAsyncTask::getLeaseExpireTime, null)
                        .set(ExtAsyncTask::getFinishedAt, now)
                        .set(ExtAsyncTask::getUpdateTime, now)
        ));
        if (updated <= 0) {
            throw new BusinessException(ExtTaskCenterResultCode.TASK_STATUS_CONFLICT, "任务状态已变更，无法取消");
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

    /**
     * 为本人任务现签 5 分钟产物下载短链（强制 {@code Content-Disposition: attachment}，防 IDOR 越权）。
     *
     * @param operator 当前操作人上下文
     * @param taskId   任务主键
     * @return 下载链接响应视图
     */
    public TaskDownloadUrlVO createMyDownloadUrl(TaskOperatorContext operator, Long taskId) {
        ExtAsyncTask task = requireOwnedTask(operator, taskId);
        if (!StringUtils.hasText(task.getArtifactObjectKey())) {
            throw new BusinessException(ExtTaskCenterResultCode.TASK_ARTIFACT_NOT_READY);
        }
        LocalDateTime now = LocalDateTime.now(clock.withZone(TaskContextSupport.SHANGHAI_ZONE));
        if (Integer.valueOf(1).equals(task.getArtifactCleaned())
                || (task.getArtifactExpireTime() != null && !task.getArtifactExpireTime().isAfter(now))) {
            throw new BusinessException(ExtTaskCenterResultCode.TASK_ARTIFACT_EXPIRED);
        }

        StorageOperations storage = storageOperationsProvider != null ? storageOperationsProvider.getIfAvailable() : null;
        if (storage == null) {
            throw new BusinessException(ExtTaskCenterResultCode.TASK_ARTIFACT_NOT_READY, "对象存储服务未启用");
        }
        String safeExt = TaskObjectKeySupport.resolveSafeArtifactExtension(task.getArtifactFilename());
        String safeFilename = TaskContextSupport.sanitizeDownloadFilename(task.getArtifactFilename(), safeExt);
        PresignedUrl presignedUrl;
        try {
            presignedUrl = storage.getPresignedUrl(PresignedDownloadRequest.builder()
                    .path(task.getArtifactObjectKey())
                    .duration(properties.getDownloadUrlTtl())
                    .downloadFilename(safeFilename)
                    .responseContentDisposition(TaskContextSupport.buildAttachmentDisposition(safeFilename))
                    .build());
        } catch (StorageException ex) {
            throw new BusinessException(ExtTaskCenterResultCode.TASK_ARTIFACT_NOT_READY, ex.getMsg(), ex);
        }
        if (presignedUrl == null || !StringUtils.hasText(presignedUrl.getUrl())) {
            throw new BusinessException(ExtTaskCenterResultCode.TASK_ARTIFACT_NOT_READY, "无法签发产物下载链接");
        }

        Instant expiration = presignedUrl.getExpiration();
        LocalDateTime expireAt = expiration != null
                ? LocalDateTime.ofInstant(expiration, TaskContextSupport.SHANGHAI_ZONE)
                : now.plus(properties.getDownloadUrlTtl());
        return TaskDownloadUrlVO.builder()
                .taskId(task.getId())
                .url(presignedUrl.getUrl())
                .filename(safeFilename)
                .fileSize(task.getArtifactFileSize() != null ? task.getArtifactFileSize() : 0L)
                .expireAt(expireAt)
                .build();
    }

    /**
     * 对已达终态的本人可重跑只读任务执行不可变重跑（基于加密还原原参数新建独立任务行并记录 {@code rerunFromTaskId}）。
     *
     * @param operator 当前操作人上下文
     * @param sourceId 来源历史任务主键
     * @return 新建任务提交回执
     */
    public TaskCreateVO rerunMyTask(TaskOperatorContext operator, Long sourceId) {
        ExtAsyncTask sourceTask = requireOwnedTask(operator, sourceId);
        AsyncTaskStatus currentStatus = parseStatus(sourceTask.getStatus());
        if (currentStatus == null || !currentStatus.isTerminal()) {
            throw new BusinessException(
                    ExtTaskCenterResultCode.TASK_RERUN_FORBIDDEN, "任务尚未达到终态，禁止重跑");
        }
        SolidAsyncTaskHandler handler = handlerRegistry.getRequired(sourceTask.getTaskCode());
        if (!handler.isRerunnable()) {
            throw new BusinessException(
                    ExtTaskCenterResultCode.TASK_RERUN_FORBIDDEN, "当前写库或受限类型任务严禁重跑");
        }
        assertPermission(operator, handler.getRequiredPermission());

        AsyncTaskSubmitCommand command = new AsyncTaskSubmitCommand(
                operator.effectiveTenantId(),
                operator.userId(),
                operator.username(),
                operator.ownerTenantId(),
                operator.superAdmin(),
                handler.getTaskCode(),
                sourceTask.getTaskName(),
                sourceTask.getParamsJson(),
                null,
                null,
                0L
        );
        Long newTaskId = taskSubmitter.submitInternal(command, sourceTask.getId());
        return TaskCreateVO.builder()
                .taskId(newTaskId)
                .taskCode(handler.getTaskCode())
                .status(AsyncTaskStatus.PENDING.name())
                .message("已创建独立重跑任务")
                .build();
    }

    private ExtAsyncTask requireOwnedTask(TaskOperatorContext operator, Long taskId) {
        if (taskId == null || taskId <= 0L) {
            throw new BusinessException(ExtTaskCenterResultCode.TASK_NOT_FOUND);
        }
        ExtAsyncTask task = TenantContextHolder.runWithTenant(
                operator.effectiveTenantId(),
                () -> taskMapper.selectOne(
                        Wrappers.<ExtAsyncTask>lambdaQuery()
                                .eq(ExtAsyncTask::getId, taskId)
                                .eq(ExtAsyncTask::getTenantId, operator.effectiveTenantId())
                                .eq(ExtAsyncTask::getOperatorUserId, operator.userId())
                )
        );
        if (task == null) {
            throw new BusinessException(ExtTaskCenterResultCode.TASK_NOT_FOUND);
        }
        return task;
    }

    private LambdaQueryWrapper<ExtAsyncTask> buildRecentQuery(Long tenantId, Long userId, List<String> statuses) {
        return Wrappers.<ExtAsyncTask>lambdaQuery()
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
                .eq(ExtAsyncTask::getTenantId, tenantId)
                .eq(ExtAsyncTask::getOperatorUserId, userId)
                .in(ExtAsyncTask::getStatus, statuses)
                .orderByDesc(ExtAsyncTask::getCreateTime)
                .orderByDesc(ExtAsyncTask::getId);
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

    private boolean hasPermission(TaskOperatorContext operator, String requiredPermission) {
        if (!StringUtils.hasText(requiredPermission)) {
            return true;
        }
        RemotePermissionService permissionService = remotePermissionServiceProvider != null
                ? remotePermissionServiceProvider.getIfAvailable()
                : null;
        if (permissionService == null) {
            return false;
        }
        ActorExecutionCheckDTO check = permissionService.checkActorExecution(
                operator.ownerTenantId(),
                operator.effectiveTenantId(),
                operator.userId(),
                requiredPermission
        );
        return check != null && check.userActive() && check.permitted();
    }

    private void assertPermission(TaskOperatorContext operator, String requiredPermission) {
        if (!hasPermission(operator, requiredPermission)) {
            throw new BusinessException(
                    ExtTaskCenterResultCode.TASK_PERMISSION_DENIED,
                    "缺少执行该异步任务所需的业务权限: " + requiredPermission
            );
        }
    }

    private String serializeParamsMap(Map<String, Object> params) {
        if (params == null || params.isEmpty()) {
            return "{}";
        }
        try {
            return objectMapper.writeValueAsString(params);
        } catch (JsonProcessingException ex) {
            throw new BusinessException(ExtTaskCenterResultCode.TASK_PARAMS_INVALID, "序列化任务业务参数失败", ex);
        }
    }

    private static AsyncTaskStatus parseStatus(String raw) {
        if (!StringUtils.hasText(raw)) {
            return null;
        }
        try {
            return AsyncTaskStatus.valueOf(raw);
        } catch (IllegalArgumentException ex) {
            return null;
        }
    }

    private static boolean isActiveStatus(String rawStatus) {
        return AsyncTaskStatus.PENDING.name().equals(rawStatus)
                || AsyncTaskStatus.RUNNING.name().equals(rawStatus);
    }

    private static long safeCount(Long val) {
        return val != null ? val : 0L;
    }

    private static int safeIntZeroOne(Integer val) {
        return Integer.valueOf(1).equals(val) ? 1 : 0;
    }
}
