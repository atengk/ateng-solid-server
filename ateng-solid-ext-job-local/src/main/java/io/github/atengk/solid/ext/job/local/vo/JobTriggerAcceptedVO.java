package io.github.atengk.solid.ext.job.local.vo;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.io.Serial;
import java.io.Serializable;
import java.time.LocalDateTime;

/**
 * 手动异步触发定时任务受理回执视图对象。
 *
 * @author Ateng
 * @since 2026-12-08
 */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class JobTriggerAcceptedVO implements Serializable {

    @Serial
    private static final long serialVersionUID = 1L;

    /**
     * 任务雪花主键
     */
    private Long jobId;

    /**
     * 任务唯一名称
     */
    private String jobName;

    /**
     * 异步投递受理时间
     */
    private LocalDateTime triggerTime;

    /**
     * 是否已被异步执行器接收排队
     */
    private boolean accepted;
}
