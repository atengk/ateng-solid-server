package io.github.atengk.solid.ext.job.local.vo;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.io.Serial;
import java.io.Serializable;
import java.time.LocalDateTime;
import java.util.Collections;
import java.util.List;

/**
 * Cron 表达式未来触发时间预演结果视图对象。
 *
 * @author Ateng
 * @since 2026-12-08
 */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class CronPreviewVO implements Serializable {

    @Serial
    private static final long serialVersionUID = 1L;

    /**
     * 表达式是否合法
     */
    private boolean valid;

    /**
     * 本次 Cron 预演实际生效的调度时区标识
     */
    private String zone;

    /**
     * 未来计划触发时间点列表（正序排列）
     */
    @Builder.Default
    private List<LocalDateTime> nextExecutionTimes = Collections.emptyList();
}
