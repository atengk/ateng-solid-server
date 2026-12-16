package io.github.atengk.solid.ext.job.local.vo;

import com.fasterxml.jackson.databind.annotation.JsonSerialize;
import io.github.atengk.boot.core.jackson.NumericLongSerializer;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.io.Serial;
import java.io.Serializable;
import java.time.LocalDateTime;

/**
 * 定时任务执行日志分页列表轻量视图对象（不含大文本堆栈与逐行日志正文）。
 *
 * @author Ateng
 * @since 2026-12-08
 */
@Data
@NoArgsConstructor
public class JobLogVO implements Serializable {

    @Serial
    private static final long serialVersionUID = 1L;

    /**
     * 日志雪花主键
     */
    private Long id;

    /**
     * 关联任务唯一名称
     */
    private String jobName;

    /**
     * MDC 链路追踪 ID
     */
    private String traceId;

    /**
     * 实际执行该任务的调度实例节点标识
     */
    private String nodeId;

    /**
     * 本次执行关联的目标租户标识（IGNORE/ITERATE 模态为 null）
     */
    private String executionTenantId;

    /**
     * 触发来源（CRON / FIXED_RATE / FIXED_DELAY / MANUAL）
     */
    private String triggerType;

    /**
     * 调度触发时间
     */
    private LocalDateTime fireTime;

    /**
     * 执行完成时间
     */
    private LocalDateTime finishTime;

    /**
     * 执行耗时（毫秒）
     */
    @JsonSerialize(using = NumericLongSerializer.class)
    private Long durationMs;

    /**
     * 执行终态
     */
    private String status;

    /**
     * 实际重试次数
     */
    private Integer retryCount;

    /**
     * 有界截断结果摘要
     */
    private String resultMsg;

    /**
     * 有界截断异常摘要
     */
    private String errorMessage;

    /**
     * 日志入库时间
     */
    private LocalDateTime createTime;
}
