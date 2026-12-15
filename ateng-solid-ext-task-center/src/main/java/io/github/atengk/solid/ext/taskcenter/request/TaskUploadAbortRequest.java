package io.github.atengk.solid.ext.taskcenter.request;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import lombok.Data;

/**
 * 主动中止异步任务上传会话请求。
 *
 * @author Ateng
 * @since 2026-12-15
 */
@Data
public class TaskUploadAbortRequest {

    /**
     * 上传初始化阶段签发的会话令牌
     */
    @NotBlank(message = "上传令牌不能为空")
    @Size(max = 128, message = "上传令牌长度不能超过 128 个字符")
    private String uploadToken;
}
