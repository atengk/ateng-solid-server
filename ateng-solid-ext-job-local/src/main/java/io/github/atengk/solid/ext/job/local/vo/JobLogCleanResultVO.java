package io.github.atengk.solid.ext.job.local.vo;

import com.fasterxml.jackson.databind.annotation.JsonSerialize;
import io.github.atengk.boot.core.jackson.NumericLongSerializer;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.io.Serial;
import java.io.Serializable;

/**
 * 定时任务过期执行日志分批清理响应视图对象。
 *
 * @author Ateng
 * @since 2026-12-08
 */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class JobLogCleanResultVO implements Serializable {

    @Serial
    private static final long serialVersionUID = 1L;

    /**
     * 本次实际物理删除的历史日志条数
     */
    @JsonSerialize(using = NumericLongSerializer.class)
    private long deletedCount;

    /**
     * 本次执行是否因达到单轮最大批次数上限而提前中止（仍存在更早历史数据待下轮继续清理）
     */
    private boolean batchLimitReached;
}
