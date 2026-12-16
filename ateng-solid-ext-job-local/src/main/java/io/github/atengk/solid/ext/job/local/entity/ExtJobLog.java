package io.github.atengk.solid.ext.job.local.entity;

import com.baomidou.mybatisplus.annotation.TableName;
import io.github.atengk.boot.mybatisplus.entity.BaseIdEntity;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;
import lombok.ToString;

import java.io.Serial;
import java.time.LocalDateTime;

/**
 * 平台轻量定时任务执行日志持久层实体，映射无租户物理硬删表 {@code ext_job_log}。
 *
 * @author Ateng
 * @since 2026-12-08
 */
@Getter
@Setter
@NoArgsConstructor
@ToString(callSuper = true)
@TableName("ext_job_log")
public class ExtJobLog extends BaseIdEntity {

    @Serial
    private static final long serialVersionUID = 1L;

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
     * 有界截断结果摘要（最长 1000 字符）
     */
    private String resultMsg;

    /**
     * 有界截断异常摘要（最长 1000 字符）
     */
    private String errorMessage;

    /**
     * 有界截断异常堆栈（上限 64KB）
     */
    private String errorStack;

    /**
     * 换行拼接实时执行日志（上限 64KB）
     */
    private String logsText;

    /**
     * 日志入库时间
     */
    private LocalDateTime createTime;
}
