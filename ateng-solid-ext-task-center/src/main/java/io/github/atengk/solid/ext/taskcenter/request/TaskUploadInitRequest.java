package io.github.atengk.solid.ext.taskcenter.request;

import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import lombok.Data;

/**
 * 异步任务导入源文件三模上传初始化请求。
 *
 * @author Ateng
 * @since 2026-12-15
 */
@Data
public class TaskUploadInitRequest {

    /**
     * 目标异步任务处理器编码
     */
    @NotBlank(message = "任务编码不能为空")
    @Size(max = 64, message = "任务编码长度不能超过 64 个字符")
    private String taskCode;

    /**
     * 客户端原始文件名
     */
    @NotBlank(message = "原始文件名不能为空")
    @Size(max = 255, message = "原始文件名长度不能超过 255 个字符")
    private String originalName;

    /**
     * 可选声明 MIME 内容类型
     */
    @Size(max = 128, message = "contentType 长度不能超过 128 个字符")
    private String contentType;

    /**
     * 源文件字节大小
     */
    @NotNull(message = "文件大小不能为空")
    @Min(value = 0L, message = "文件大小不能为负数")
    private Long fileSize;
}
