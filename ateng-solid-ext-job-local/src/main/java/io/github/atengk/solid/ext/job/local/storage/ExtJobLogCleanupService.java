package io.github.atengk.solid.ext.job.local.storage;

import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import io.github.atengk.boot.core.context.TenantContextHolder;
import io.github.atengk.solid.ext.job.local.entity.ExtJobLog;
import io.github.atengk.solid.ext.job.local.mapper.ExtJobLogMapper;
import io.github.atengk.solid.ext.job.local.properties.SolidExtJobLocalProperties;
import io.github.atengk.solid.ext.job.local.vo.JobLogCleanResultVO;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;

import java.time.LocalDateTime;
import java.util.List;

/**
 * 基于标准 ANSI 两步法（先分页检出过期主键，再按主键批删）的零方言定时任务历史日志分批清理服务。
 *
 * @author Ateng
 * @since 2026-12-08
 */
@Slf4j
@RequiredArgsConstructor
public class ExtJobLogCleanupService {

    private final ExtJobLogMapper extJobLogMapper;
    private final SolidExtJobLocalProperties properties;

    /**
     * 按保留天数清理过期的任务执行历史日志。
     *
     * @param retentionDays 日志保留天数（仅清理早于当前时间减去保留天数的记录）
     * @return 有界分批清理统计结果
     */
    public JobLogCleanResultVO cleanExpiredLogs(int retentionDays) {
        int safeDays = Math.max(1, retentionDays);
        LocalDateTime expireBefore = LocalDateTime.now().minusDays(safeDays);
        return cleanExpiredLogsBefore(expireBefore);
    }

    /**
     * 清理触发时间严格早于指定基准截止时间的历史日志记录（受单批大小与单轮最大批次数双重约束）。
     *
     * @param expireBefore 清理截止基准时间（严格小于此时间将被删除）
     * @return 有界分批清理统计结果
     */
    public JobLogCleanResultVO cleanExpiredLogsBefore(LocalDateTime expireBefore) {
        if (expireBefore == null) {
            return new JobLogCleanResultVO(0L, false);
        }
        int batchSize = Math.max(1, properties.getLogCleanBatchSize());
        int maxBatches = Math.max(1, properties.getLogCleanMaxBatchesPerRun());

        return TenantContextHolder.runWithoutTenant(() -> {
            long totalDeleted = 0L;
            boolean batchLimitReached = false;

            for (int round = 0; round < maxBatches; round++) {
                // 1. ANSI 两步法第一步：仅查询待清理主键，禁用 COUNT 统计
                Page<ExtJobLog> idPage = extJobLogMapper.selectPage(
                        new Page<>(1, batchSize, false),
                        Wrappers.<ExtJobLog>lambdaQuery()
                                .select(ExtJobLog::getId)
                                .lt(ExtJobLog::getFireTime, expireBefore)
                                .orderByAsc(ExtJobLog::getFireTime)
                                .orderByAsc(ExtJobLog::getId)
                );
                List<ExtJobLog> rows = idPage != null ? idPage.getRecords() : null;
                if (rows == null || rows.isEmpty()) {
                    break;
                }

                List<Long> ids = rows.stream()
                        .map(ExtJobLog::getId)
                        .filter(id -> id != null && id > 0L)
                        .toList();
                if (ids.isEmpty()) {
                    break;
                }

                // 2. ANSI 两步法第二步：按主键集合精确物理批量删除
                int affected = extJobLogMapper.deleteByIds(ids);
                totalDeleted += Math.max(0, affected);

                if (rows.size() < batchSize) {
                    break;
                }
                if (round == maxBatches - 1) {
                    batchLimitReached = true;
                }
            }

            if (totalDeleted > 0L || batchLimitReached) {
                log.info("分批清理过期定时任务执行日志完成 [expireBefore={}, deletedCount={}, batchLimitReached={}]",
                        expireBefore, totalDeleted, batchLimitReached);
            }
            return new JobLogCleanResultVO(totalDeleted, batchLimitReached);
        });
    }
}
