package io.github.atengk.solid.ext.file.request;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import lombok.Data;

/**
 * 上传初始化请求模型。
 *
 * @author Ateng
 * @since 2026-12-04
 */
@Data
public class FileUploadInitRequest {

    /**
     * 原始文件名
     */
    @NotBlank(message = "文件名不能为空")
    @Size(max = 255, message = "文件名长度不能超过 255 个字符")
    private String originalName;

    /**
     * 客户端申报 MIME 类型
     */
    @Size(max = 128, message = "MIME 类型长度不能超过 128 个字符")
    private String contentType;

    /**
     * 文件精确字节大小
     */
    @NotNull(message = "文件大小不能为空")
    private Long fileSize;

    /**
     * 访问级别（PRIVATE / PUBLIC，默认 PRIVATE）
     */
    @Size(max = 16, message = "访问级别长度不能超过 16 个字符")
    private String accessLevel;

    /**
     * 可选业务类型标识
     */
    @Size(max = 64, message = "业务类型长度不能超过 64 个字符")
    private String bizType;

    /**
     * 可选业务关联主键
     */
    @Size(max = 64, message = "业务主键长度不能超过 64 个字符")
    private String bizId;

    /**
     * 可选备注
     */
    @Size(max = 500, message = "备注长度不能超过 500 个字符")
    private String remark;

    /**
     * 可选客户端预计算文件内容 SHA-256 摘要（64 位十六进制，用于安全作用域内复制秒传与确认验真）
     */
    @Size(max = 64, message = "SHA-256 摘要长度不能超过 64 个字符")
    private String contentSha256;
}
