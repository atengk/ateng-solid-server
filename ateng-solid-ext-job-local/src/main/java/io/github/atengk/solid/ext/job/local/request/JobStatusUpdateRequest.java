package io.github.atengk.solid.ext.job.local.request;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import lombok.Data;

/**
 * 定时任务启停状态切换请求体。
 *
 * @author Ateng
 * @since 2026-12-08
 */
@Data
public class JobStatusUpdateRequest {

    /**
     * 目标运行状态（仅支持 RUNNING 或 PAUSED）
     */
    @NotBlank(message = "目标状态不能为空")
    @Size(max = 32, message = "状态编码长度不能超过 32 个字符")
    private String status;
}
