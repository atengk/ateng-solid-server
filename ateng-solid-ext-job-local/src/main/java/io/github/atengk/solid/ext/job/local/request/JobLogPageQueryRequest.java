package io.github.atengk.solid.ext.job.local.request;

import io.github.atengk.boot.core.model.PageQuery;
import jakarta.validation.constraints.Size;
import lombok.Data;
import lombok.EqualsAndHashCode;
import org.springframework.format.annotation.DateTimeFormat;

import java.time.LocalDateTime;

/**
 * 定时任务执行日志分页检索请求。
 *
 * @author Ateng
 * @since 2026-12-08
 */
@Data
@EqualsAndHashCode(callSuper = true)
public class JobLogPageQueryRequest extends PageQuery {

    /**
     * 关联任务名称关键字（包含模糊匹配）
     */
    @Size(max = 120, message = "任务名称关键字长度不能超过 120 个字符")
    private String jobName;

    /**
     * 执行终态筛选
     */
    @Size(max = 32, message = "执行终态编码长度不能超过 32 个字符")
    private String status;

    /**
     * 触发来源筛选（CRON / FIXED_RATE / FIXED_DELAY / MANUAL）
     */
    @Size(max = 32, message = "触发类型编码长度不能超过 32 个字符")
    private String triggerType;

    /**
     * 链路追踪号精确匹配
     */
    @Size(max = 64, message = "链路追踪 ID 长度不能超过 64 个字符")
    private String traceId;

    /**
     * 执行节点标识（包含模糊匹配）
     */
    @Size(max = 128, message = "执行节点标识长度不能超过 128 个字符")
    private String nodeId;

    /**
     * 执行租户标识精确匹配
     */
    @Size(max = 64, message = "执行租户标识长度不能超过 64 个字符")
    private String executionTenantId;

    /**
     * 调度触发起始时间（含）
     */
    @DateTimeFormat(pattern = "yyyy-MM-dd HH:mm:ss")
    private LocalDateTime fireTimeStart;

    /**
     * 调度触发截止时间（含）
     */
    @DateTimeFormat(pattern = "yyyy-MM-dd HH:mm:ss")
    private LocalDateTime fireTimeEnd;
}
