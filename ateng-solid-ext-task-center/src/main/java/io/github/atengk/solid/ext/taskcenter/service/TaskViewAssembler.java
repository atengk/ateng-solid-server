package io.github.atengk.solid.ext.taskcenter.service;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.github.atengk.solid.common.spi.task.AsyncTaskResultSummary;
import io.github.atengk.solid.common.spi.task.AsyncTaskStatus;
import io.github.atengk.solid.common.spi.task.SolidAsyncTaskHandler;
import io.github.atengk.solid.ext.taskcenter.engine.TaskHandlerRegistry;
import io.github.atengk.solid.ext.taskcenter.engine.TaskProgressSnapshot;
import io.github.atengk.solid.ext.taskcenter.entity.ExtAsyncTask;
import io.github.atengk.solid.ext.taskcenter.support.TaskContextSupport;
import io.github.atengk.solid.ext.taskcenter.vo.TaskDetailVO;
import io.github.atengk.solid.ext.taskcenter.vo.TaskHandlerMetaVO;
import io.github.atengk.solid.ext.taskcenter.vo.TaskItemVO;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.util.StringUtils;

import java.time.Clock;
import java.time.LocalDateTime;
import java.util.Collections;
import java.util.Map;

/**
 * 异步任务台账实体与管理台视图对象安全组装器（阻断密文 {@code paramsJson} 外泄，权威计算交互能力标记）。
 *
 * @author Ateng
 * @since 2026-12-15
 */
@Slf4j
@RequiredArgsConstructor
public class TaskViewAssembler {

    private static final TypeReference<Map<String, Object>> MAP_TYPE = new TypeReference<>() {
    };

    private final TaskHandlerRegistry handlerRegistry;
    private final ObjectMapper objectMapper;
    private final Clock clock;

    /**
     * 将处理器 SPI 元数据转换为前端可用元信息视图。
     *
     * @param handler 异步任务处理器
     * @return 元数据视图对象
     */
    public TaskHandlerMetaVO toHandlerMetaVO(SolidAsyncTaskHandler handler) {
        return TaskHandlerMetaVO.builder()
                .taskCode(handler.getTaskCode())
                .displayName(handler.getDisplayName())
                .taskType(handler.getTaskType().name())
                .commitMode(handler.getCommitMode().name())
                .rerunnable(handler.isRerunnable())
                .sourceFileRequired(handler.isSourceFileRequired())
                .allowedSourceExtensions(handler.getAllowedSourceExtensions())
                .maxSourceFileBytes(handler.getMaxSourceFileBytes())
                .maxRows(handler.getMaxRows())
                .build();
    }

    /**
     * 组装轻量任务列表行视图（按需叠加 Redis 热进度快照，严格屏蔽全租户治理视角的下载与重跑能力）。
     *
     * @param entity       任务台账实体
     * @param hotProgress  可选热进度快照（可空）
     * @param isMyView     是否本人自服务视角（{@code false} 代表全租户治理视角，恒禁下载与重跑）
     * @return 任务列表项视图对象
     */
    public TaskItemVO toItemVO(ExtAsyncTask entity, TaskProgressSnapshot hotProgress, boolean isMyView) {
        LocalDateTime now = LocalDateTime.now(clock.withZone(TaskContextSupport.SHANGHAI_ZONE));
        AsyncTaskStatus statusEnum = parseStatus(entity.getStatus());
        boolean active = isActive(statusEnum);
        TaskProgressSnapshot effectiveProgress = active ? hotProgress : null;
        SolidAsyncTaskHandler handler = handlerRegistry.find(entity.getTaskCode()).orElse(null);

        boolean hasArtifact = StringUtils.hasText(entity.getArtifactObjectKey());
        boolean artifactCleaned = Integer.valueOf(1).equals(entity.getArtifactCleaned());
        boolean canDownload = isMyView && canDownloadArtifact(entity, now);
        boolean canRerun = isMyView
                && statusEnum != null
                && statusEnum.isTerminal()
                && handler != null
                && handler.isRerunnable();

        return TaskItemVO.builder()
                .id(entity.getId())
                .tenantId(entity.getTenantId())
                .rerunFromTaskId(entity.getRerunFromTaskId())
                .taskCode(entity.getTaskCode())
                .taskName(entity.getTaskName())
                .taskType(entity.getTaskType())
                .commitMode(entity.getCommitMode())
                .status(entity.getStatus())
                .progress(effectiveProgress != null ? effectiveProgress.progress() : safeInt(entity.getProgress()))
                .stageMessage(effectiveProgress != null ? effectiveProgress.stageMessage() : entity.getStageMessage())
                .totalCount(effectiveProgress != null ? effectiveProgress.totalCount() : safeLong(entity.getTotalCount()))
                .processedCount(effectiveProgress != null
                        ? effectiveProgress.processedCount()
                        : safeLong(entity.getProcessedCount()))
                .successCount(effectiveProgress != null
                        ? effectiveProgress.successCount()
                        : safeLong(entity.getSuccessCount()))
                .failCount(effectiveProgress != null ? effectiveProgress.failCount() : safeLong(entity.getFailCount()))
                .errorCode(entity.getErrorCode())
                .errorMessage(entity.getErrorMessage())
                .operatorUserId(entity.getOperatorUserId())
                .operatorUsername(entity.getOperatorUsername())
                .paramsDisplay(parseParamsDisplay(entity.getParamsDisplayJson()))
                .sourceFilename(entity.getSourceFilename())
                .sourceFileSize(safeLong(entity.getSourceFileSize()))
                .artifactFilename(entity.getArtifactFilename())
                .artifactFileSize(safeLong(entity.getArtifactFileSize()))
                .artifactExpireTime(entity.getArtifactExpireTime())
                .artifactCleaned(artifactCleaned)
                .hasArtifact(hasArtifact)
                .canCancel(active)
                .canDownload(canDownload)
                .canRerun(canRerun)
                .startedAt(entity.getStartedAt())
                .finishedAt(entity.getFinishedAt())
                .createTime(entity.getCreateTime())
                .build();
    }

    /**
     * 组装任务详情视图（包含截断纠错预览摘要，严禁返回密文或还原 {@code paramsJson}）。
     *
     * @param entity      任务台账实体
     * @param hotProgress 可选热进度快照
     * @param isMyView    是否本人自服务视角
     * @return 任务详情视图对象
     */
    public TaskDetailVO toDetailVO(ExtAsyncTask entity, TaskProgressSnapshot hotProgress, boolean isMyView) {
        LocalDateTime now = LocalDateTime.now(clock.withZone(TaskContextSupport.SHANGHAI_ZONE));
        AsyncTaskStatus statusEnum = parseStatus(entity.getStatus());
        boolean active = isActive(statusEnum);
        TaskProgressSnapshot effectiveProgress = active ? hotProgress : null;
        SolidAsyncTaskHandler handler = handlerRegistry.find(entity.getTaskCode()).orElse(null);

        boolean hasArtifact = StringUtils.hasText(entity.getArtifactObjectKey());
        boolean artifactCleaned = Integer.valueOf(1).equals(entity.getArtifactCleaned());
        boolean canDownload = isMyView && canDownloadArtifact(entity, now);
        boolean canRerun = isMyView
                && statusEnum != null
                && statusEnum.isTerminal()
                && handler != null
                && handler.isRerunnable();

        return TaskDetailVO.builder()
                .id(entity.getId())
                .tenantId(entity.getTenantId())
                .rerunFromTaskId(entity.getRerunFromTaskId())
                .taskCode(entity.getTaskCode())
                .taskName(entity.getTaskName())
                .taskType(entity.getTaskType())
                .commitMode(entity.getCommitMode())
                .status(entity.getStatus())
                .progress(effectiveProgress != null ? effectiveProgress.progress() : safeInt(entity.getProgress()))
                .stageMessage(effectiveProgress != null ? effectiveProgress.stageMessage() : entity.getStageMessage())
                .totalCount(effectiveProgress != null ? effectiveProgress.totalCount() : safeLong(entity.getTotalCount()))
                .processedCount(effectiveProgress != null
                        ? effectiveProgress.processedCount()
                        : safeLong(entity.getProcessedCount()))
                .successCount(effectiveProgress != null
                        ? effectiveProgress.successCount()
                        : safeLong(entity.getSuccessCount()))
                .failCount(effectiveProgress != null ? effectiveProgress.failCount() : safeLong(entity.getFailCount()))
                .errorCode(entity.getErrorCode())
                .errorMessage(entity.getErrorMessage())
                .operatorUserId(entity.getOperatorUserId())
                .operatorUsername(entity.getOperatorUsername())
                .paramsDisplay(parseParamsDisplay(entity.getParamsDisplayJson()))
                .resultSummary(parseResultSummary(entity.getResultSummaryJson()))
                .sourceFilename(entity.getSourceFilename())
                .sourceFileSize(safeLong(entity.getSourceFileSize()))
                .artifactFilename(entity.getArtifactFilename())
                .artifactFileSize(safeLong(entity.getArtifactFileSize()))
                .artifactExpireTime(entity.getArtifactExpireTime())
                .artifactCleaned(artifactCleaned)
                .hasArtifact(hasArtifact)
                .canCancel(active)
                .canDownload(canDownload)
                .canRerun(canRerun)
                .traceId(entity.getTraceId())
                .startedAt(entity.getStartedAt())
                .finishedAt(entity.getFinishedAt())
                .createTime(entity.getCreateTime())
                .build();
    }

    /**
     * 权威判断目标任务当前是否可由本人签发下载短链。
     *
     * @param entity 任务台账实体
     * @param now    当前东八区时间
     * @return 产物就绪且尚未过期清理返回 {@code true}
     */
    public static boolean canDownloadArtifact(ExtAsyncTask entity, LocalDateTime now) {
        if (entity == null || !StringUtils.hasText(entity.getArtifactObjectKey())) {
            return false;
        }
        if (Integer.valueOf(1).equals(entity.getArtifactCleaned())) {
            return false;
        }
        LocalDateTime expireTime = entity.getArtifactExpireTime();
        return expireTime == null || expireTime.isAfter(now);
    }

    private Map<String, Object> parseParamsDisplay(String json) {
        if (!StringUtils.hasText(json)) {
            return Collections.emptyMap();
        }
        try {
            Map<String, Object> parsed = objectMapper.readValue(json, MAP_TYPE);
            return parsed != null ? Collections.unmodifiableMap(parsed) : Collections.emptyMap();
        } catch (Exception ex) {
            log.debug("反序列化脱敏参数摘要失败（已回退空映射）: error={}", ex.getMessage());
            return Collections.emptyMap();
        }
    }

    private AsyncTaskResultSummary parseResultSummary(String json) {
        if (!StringUtils.hasText(json)) {
            return null;
        }
        try {
            return objectMapper.readValue(json, AsyncTaskResultSummary.class);
        } catch (Exception ex) {
            log.debug("反序列化任务结果摘要失败: error={}", ex.getMessage());
            return null;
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

    private static boolean isActive(AsyncTaskStatus status) {
        return status == AsyncTaskStatus.PENDING || status == AsyncTaskStatus.RUNNING;
    }

    private static int safeInt(Integer value) {
        return value != null ? value : 0;
    }

    private static long safeLong(Long value) {
        return value != null ? value : 0L;
    }
}
