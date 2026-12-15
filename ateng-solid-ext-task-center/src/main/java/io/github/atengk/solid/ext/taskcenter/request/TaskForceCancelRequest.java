package io.github.atengk.solid.ext.taskcenter.request;

import jakarta.validation.constraints.Size;
import lombok.Data;

/**
 * 全租户治理管理员强制取消未决任务请求。
 *
 * @author Ateng
 * @since 2026-12-15
 */
@Data
public class TaskForceCancelRequest {

    /**
     * 可选强制取消原因备注（将经清洗截断后写入任务错误摘要）
     */
    @Size(max = 255, message = "强制取消原因长度不能超过 255 个字符")
    private String reason;
}
