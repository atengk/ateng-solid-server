package io.github.atengk.solid.ext.ai.request;

import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import lombok.Data;

import java.io.Serial;
import java.io.Serializable;

/**
 * 知识库文档三模自适应上传会话初始化请求体（单文件上限 20MB，支持 PDF/DOCX/XLSX/TXT/MD）。
 *
 * @author Ateng
 * @since 2026-12-17
 */
@Data
public class AiKbDocUploadInitRequest implements Serializable {

    @Serial
    private static final long serialVersionUID = 1L;

    /**
     * 原始上传文件名（需包含受支持的扩展名）
     */
    @NotBlank(message = "上传文件名不能为空")
    @Size(max = 255, message = "文件名长度不能超过 255 个字符")
    private String filename;

    /**
     * 文件真实字节数
     */
    @NotNull(message = "文件字节大小不能为空")
    @Min(value = 1, message = "文件大小必须大于 0 字节")
    private Long fileSize;
}
