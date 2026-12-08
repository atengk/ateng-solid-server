package io.github.atengk.solid.ext.job.local.request;

import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotNull;
import lombok.Data;

/**
 * 手工分批清理过期任务执行日志请求体。
 *
 * @author Ateng
 * @since 2026-12-08
 */
@Data
public class JobLogCleanRequest {

    /**
     * 保留最近天数（强制限定 1 ~ 365 天，禁止 0 天全表清空）
     */
    @NotNull(message = "日志保留天数不能为空")
    @Min(value = 1, message = "日志保留天数至少为 1 天")
    @Max(value = 365, message = "手工清理日志保留天数不能超过 365 天")
    private Integer retentionDays;
}
