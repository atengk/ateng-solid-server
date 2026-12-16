package io.github.atengk.solid.ext.job.local.service;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import io.github.atengk.boot.core.context.TenantContextHolder;
import io.github.atengk.boot.core.exception.BusinessException;
import io.github.atengk.boot.core.model.PageResult;
import io.github.atengk.solid.common.result.CommonBizResultCode;
import io.github.atengk.solid.ext.job.local.entity.ExtJobLog;
import io.github.atengk.solid.ext.job.local.enums.ExtJobLocalResultCode;
import io.github.atengk.solid.ext.job.local.enums.JobLogStatusEnum;
import io.github.atengk.solid.ext.job.local.enums.LocalJobTriggerTypeEnum;
import io.github.atengk.solid.ext.job.local.mapper.ExtJobLogMapper;
import io.github.atengk.solid.ext.job.local.request.JobLogCleanRequest;
import io.github.atengk.solid.ext.job.local.request.JobLogPageQueryRequest;
import io.github.atengk.solid.ext.job.local.storage.ExtJobLogCleanupService;
import io.github.atengk.solid.ext.job.local.support.ExtJobLocalContextSupport;
import io.github.atengk.solid.ext.job.local.support.ExtJobLocalPlatformAccessSupport;
import io.github.atengk.solid.ext.job.local.vo.JobLogCleanResultVO;
import io.github.atengk.solid.ext.job.local.vo.JobLogDetailVO;
import io.github.atengk.solid.ext.job.local.vo.JobLogVO;
import lombok.RequiredArgsConstructor;
import org.springframework.util.StringUtils;

import java.util.Arrays;
import java.util.Collections;
import java.util.List;

/**
 * 定时任务执行日志分页检索、详情查看与有界手工清理服务。
 *
 * @author Ateng
 * @since 2026-12-08
 */
@RequiredArgsConstructor
public class ExtJobLocalLogService {

    private final ExtJobLogMapper extJobLogMapper;
    private final ExtJobLogCleanupService cleanupService;
    private final ExtJobLocalPlatformAccessSupport platformAccessSupport;

    /**
     * 分页检索定时任务执行日志（列表查询显式剥离 {@code error_stack} 与 {@code logs_text} 大字段）。
     *
     * @param query 分页与多维筛选条件
     * @return 日志轻量分页视图
     */
    public PageResult<JobLogVO> pageLogs(JobLogPageQueryRequest query) {
        platformAccessSupport.requirePlatformAdmin();
        if (query != null) {
            ExtJobLocalContextSupport.assertValidTimeRange(query.getFireTimeStart(), query.getFireTimeEnd());
        }
        long current = query != null ? query.safeCurrent() : 1L;
        long size = Math.min(
                query != null ? query.safeSize() : 10L,
                ExtJobLocalContextSupport.DEFAULT_MAX_PAGE_SIZE
        );

        String statusFilter = normalizeOptionalLogStatus(query != null ? query.getStatus() : null);
        String triggerTypeFilter = normalizeOptionalTriggerType(query != null ? query.getTriggerType() : null);
        String traceIdFilter = ExtJobLocalContextSupport.trimToNull(query != null ? query.getTraceId() : null);
        String nodeIdFilter = ExtJobLocalContextSupport.trimToNull(query != null ? query.getNodeId() : null);
        String executionTenantIdFilter = ExtJobLocalContextSupport.trimToNull(
                query != null ? query.getExecutionTenantId() : null
        );

        LambdaQueryWrapper<ExtJobLog> wrapper = Wrappers.<ExtJobLog>lambdaQuery()
                .select(
                        ExtJobLog.class,
                        tableField -> !"error_stack".equalsIgnoreCase(tableField.getColumn())
                                && !"logs_text".equalsIgnoreCase(tableField.getColumn())
                )
                .eq(statusFilter != null, ExtJobLog::getStatus, statusFilter)
                .eq(triggerTypeFilter != null, ExtJobLog::getTriggerType, triggerTypeFilter)
                .eq(traceIdFilter != null, ExtJobLog::getTraceId, traceIdFilter)
                .eq(executionTenantIdFilter != null, ExtJobLog::getExecutionTenantId, executionTenantIdFilter)
                .ge(query != null && query.getFireTimeStart() != null, ExtJobLog::getFireTime,
                        query != null ? query.getFireTimeStart() : null)
                .le(query != null && query.getFireTimeEnd() != null, ExtJobLog::getFireTime,
                        query != null ? query.getFireTimeEnd() : null)
                .orderByDesc(ExtJobLog::getFireTime)
                .orderByDesc(ExtJobLog::getId);
        if (query != null) {
            ExtJobLocalContextSupport.applyContainsLike(wrapper, ExtJobLog::getJobName, query.getJobName());
            ExtJobLocalContextSupport.applyContainsLike(wrapper, ExtJobLog::getNodeId, nodeIdFilter);
        }

        Page<ExtJobLog> page = TenantContextHolder.runWithoutTenant(() ->
                extJobLogMapper.selectPage(new Page<>(current, size), wrapper)
        );
        return ExtJobLocalContextSupport.toPageResult(page, entity -> fillLogVO(new JobLogVO(), entity));
    }

    /**
     * 查询单条执行日志完整详情（含异常完整堆栈与实时执行日志行数组）。
     *
     * @param logId 日志雪花主键
     * @return 日志详情视图
     */
    public JobLogDetailVO getLogDetail(Long logId) {
        platformAccessSupport.requirePlatformAdmin();
        if (logId == null || logId <= 0L) {
            throw new BusinessException(ExtJobLocalResultCode.JOB_LOG_NOT_FOUND);
        }
        ExtJobLog entity = TenantContextHolder.runWithoutTenant(() -> extJobLogMapper.selectById(logId));
        if (entity == null) {
            throw new BusinessException(ExtJobLocalResultCode.JOB_LOG_NOT_FOUND);
        }
        JobLogDetailVO vo = fillLogVO(new JobLogDetailVO(), entity);
        vo.setErrorStack(entity.getErrorStack());
        vo.setLogs(splitLogsLines(entity.getLogsText()));
        return vo;
    }

    /**
     * 手工触发一轮有界 ANSI 两步分批清理（保留天数强制限定 1~365）。
     *
     * @param request 清理参数请求体
     * @return 清理条数与批数上限标记
     */
    public JobLogCleanResultVO cleanLogs(JobLogCleanRequest request) {
        platformAccessSupport.requirePlatformAdmin();
        if (request == null || request.getRetentionDays() == null
                || request.getRetentionDays() < 1 || request.getRetentionDays() > 365) {
            throw new BusinessException(CommonBizResultCode.PARAM_INVALID, "手工清理日志保留天数必须介于 1 与 365 之间");
        }
        return cleanupService.cleanExpiredLogs(request.getRetentionDays());
    }

    private static <T extends JobLogVO> T fillLogVO(T vo, ExtJobLog entity) {
        vo.setId(entity.getId());
        vo.setJobName(entity.getJobName());
        vo.setTraceId(entity.getTraceId());
        vo.setNodeId(entity.getNodeId());
        vo.setExecutionTenantId(entity.getExecutionTenantId());
        vo.setTriggerType(entity.getTriggerType());
        vo.setFireTime(entity.getFireTime());
        vo.setFinishTime(entity.getFinishTime());
        vo.setDurationMs(entity.getDurationMs());
        vo.setStatus(entity.getStatus());
        vo.setRetryCount(entity.getRetryCount());
        vo.setResultMsg(entity.getResultMsg());
        vo.setErrorMessage(entity.getErrorMessage());
        vo.setCreateTime(entity.getCreateTime());
        return vo;
    }

    private static List<String> splitLogsLines(String logsText) {
        if (!StringUtils.hasText(logsText)) {
            return Collections.emptyList();
        }
        return Arrays.asList(logsText.split("\\r?\\n"));
    }

    private static String normalizeOptionalLogStatus(String raw) {
        String normalized = ExtJobLocalContextSupport.trimUpperToNull(raw);
        if (normalized == null) {
            return null;
        }
        for (JobLogStatusEnum item : JobLogStatusEnum.values()) {
            if (item.getCode().equals(normalized)) {
                return item.getCode();
            }
        }
        throw new BusinessException(CommonBizResultCode.PARAM_INVALID, "不支持的任务执行状态: " + raw);
    }

    private static String normalizeOptionalTriggerType(String raw) {
        String normalized = ExtJobLocalContextSupport.trimUpperToNull(raw);
        if (normalized == null) {
            return null;
        }
        for (LocalJobTriggerTypeEnum item : LocalJobTriggerTypeEnum.values()) {
            if (item.getCode().equals(normalized)) {
                return item.getCode();
            }
        }
        throw new BusinessException(CommonBizResultCode.PARAM_INVALID, "不支持的触发来源: " + raw);
    }
}
