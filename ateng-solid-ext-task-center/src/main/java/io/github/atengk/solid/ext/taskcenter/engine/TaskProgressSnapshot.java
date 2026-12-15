package io.github.atengk.solid.ext.taskcenter.engine;

import java.io.Serial;
import java.io.Serializable;

/**
 * 异步任务实时运行进度热缓存快照。
 *
 * @param totalCount     总数据条数
 * @param processedCount 已处理条数
 * @param successCount   成功条数
 * @param failCount      失败条数
 * @param progress       进度百分比（0~100）
 * @param stageMessage   当前阶段提示文案
 * @author Ateng
 * @since 2026-12-15
 */
public record TaskProgressSnapshot(
        long totalCount,
        long processedCount,
        long successCount,
        long failCount,
        int progress,
        String stageMessage
) implements Serializable {

    @Serial
    private static final long serialVersionUID = 1L;

    /**
     * 按已处理条数与总条数安全换算百分比（0~100）。
     *
     * @param processedCount 已处理条数
     * @param totalCount     总条数
     * @return 夹逼后的百分比
     */
    public static int computeProgress(long processedCount, long totalCount) {
        if (totalCount <= 0L || processedCount <= 0L) {
            return 0;
        }
        long pct = (processedCount * 100L) / totalCount;
        return (int) Math.min(100L, Math.max(0L, pct));
    }
}
