package io.github.atengk.solid.ext.ai.request;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import lombok.Data;

import java.io.Serial;
import java.io.Serializable;

/**
 * 直接录入纯文本 / Markdown 手工 FAQ 文档请求体（跳过文件上传直接触发分段与索引入库）。
 *
 * @author Ateng
 * @since 2026-12-17
 */
@Data
public class AiKbManualDocCreateRequest implements Serializable {

    @Serial
    private static final long serialVersionUID = 1L;

    /**
     * 文档标题
     */
    @NotBlank(message = "文档标题不能为空")
    @Size(max = 255, message = "文档标题长度不能超过 255 个字符")
    private String docName;

    /**
     * 文本格式（TXT / MD，默认 MD）
     */
    private String fileFormat;

    /**
     * 文档正文内容
     */
    @NotBlank(message = "文档正文内容不能为空")
    @Size(max = 1_000_000, message = "手工文本正文不能超过 1,000,000 个字符")
    private String content;
}
