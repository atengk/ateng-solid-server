package io.github.atengk.solid.ext.document.request;

import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import lombok.Data;

import java.io.Serial;
import java.io.Serializable;

/**
 * 大 PDF（{@code <= 20MB}）治理上传初始化请求参数。
 *
 * @author Ateng
 * @since 2026-12-17
 */
@Data
public class DocGovernUploadInitRequest implements Serializable {

    @Serial
    private static final long serialVersionUID = 1L;

    /**
     * 原始 PDF 文件名
     */
    @NotBlank(message = "文件名不能为空")
    @Size(max = 255, message = "文件名长度不能超过 255")
    private String filename;

    /**
     * 申报文件字节大小（必须 >= 1 且 <= maxPdfInputBytes）
     */
    @NotNull(message = "文件大小不能为空")
    @Min(value = 1, message = "文件大小必须大于 0")
    private Long fileSize;

    /**
     * 声明 MIME 类型（默认 application/pdf）
     */
    @Size(max = 128, message = "MIME 类型长度不能超过 128")
    private String contentType;
}
