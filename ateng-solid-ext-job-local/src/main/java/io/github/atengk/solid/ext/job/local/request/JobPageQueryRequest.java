package io.github.atengk.solid.ext.job.local.request;

import io.github.atengk.boot.core.model.PageQuery;
import jakarta.validation.constraints.Size;
import lombok.Data;
import lombok.EqualsAndHashCode;

/**
 * 定时任务台账分页检索请求。
 *
 * @author Ateng
 * @since 2026-12-08
 */
@Data
@EqualsAndHashCode(callSuper = true)
public class JobPageQueryRequest extends PageQuery {

    /**
     * 任务唯一名称关键字（包含模糊匹配）
     */
    @Size(max = 120, message = "任务名称关键字长度不能超过 120 个字符")
    private String jobName;

    /**
     * 任务来源筛选（STATIC / DYNAMIC）
     */
    @Size(max = 16, message = "任务来源编码长度不能超过 16 个字符")
    private String jobSource;

    /**
     * 运行状态筛选（RUNNING / PAUSED）
     */
    @Size(max = 32, message = "运行状态编码长度不能超过 32 个字符")
    private String status;

    /**
     * 触发类型筛选（CRON / FIXED_RATE / FIXED_DELAY / MANUAL）
     */
    @Size(max = 32, message = "触发类型编码长度不能超过 32 个字符")
    private String triggerType;
}
