package io.github.atengk.solid.ext.job.local.handler;

import io.github.atengk.boot.job.local.annotation.LocalJob;
import io.github.atengk.boot.job.local.model.JobContext;
import io.github.atengk.solid.ext.job.local.properties.SolidExtJobLocalProperties;
import io.github.atengk.solid.ext.job.local.storage.ExtJobLogCleanupService;
import io.github.atengk.solid.ext.job.local.vo.JobLogCleanResultVO;
import lombok.RequiredArgsConstructor;

/**
 * 定时任务执行日志默认内置夜间低峰清理静态任务（{@code extJobLocalLogCleanupJob}）。
 *
 * @author Ateng
 * @since 2026-12-08
 */
@RequiredArgsConstructor
public class ExtJobLocalLogCleanupJob {

    /**
     * 内置日志清理任务唯一名称
     */
    public static final String JOB_NAME = "extJobLocalLogCleanupJob";

    private final ExtJobLogCleanupService cleanupService;
    private final SolidExtJobLocalProperties properties;

    /**
     * 定期执行有界分批清理超出保留天数的历史执行日志（可通过控制台覆盖调整 Cron 与启停状态）。
     *
     * @param context 调度执行上下文
     * @return 本轮清理摘要文案
     */
    @LocalJob(
            name = JOB_NAME,
            cron = "0 30 3 * * ?",
            clusterLock = true,
            description = "定期分批清理过期定时任务执行日志"
    )
    public String cleanupExpiredLogs(JobContext context) {
        int retentionDays = properties.getLogRetentionDays();
        JobLogCleanResultVO result = cleanupService.cleanExpiredLogs(retentionDays);
        String summary = String.format(
                "清理过期任务日志完成：保留最近 %d 天，本轮物理删除 %d 条%s",
                retentionDays,
                result.getDeletedCount(),
                result.isBatchLimitReached() ? "（已达单轮最大批数上限）" : ""
        );
        if (context != null) {
            context.log(summary);
        }
        return summary;
    }
}
