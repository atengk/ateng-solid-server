package io.github.atengk.solid.ext.file.request;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import lombok.Data;

/**
 * 主动中止上传请求模型。
 *
 * @author Ateng
 * @since 2026-12-04
 */
@Data
public class FileUploadAbortRequest {

    /**
     * 上传初始化颁发的会话令牌
     */
    @NotBlank(message = "uploadToken 不能为空")
    @Size(max = 128, message = "uploadToken 长度不合法")
    private String uploadToken;
}
