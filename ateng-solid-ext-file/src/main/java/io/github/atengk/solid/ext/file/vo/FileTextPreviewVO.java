package io.github.atengk.solid.ext.file.vo;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

/**
 * 纯文本文件安全在线预览响应模型（仅返回 UTF-8 纯文本内容，严禁 HTML 拼接）。
 *
 * @author Ateng
 * @since 2026-12-04
 */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class FileTextPreviewVO {

    /**
     * 附件主键
     */
    private Long id;

    /**
     * 原始文件名
     */
    private String originalName;

    /**
     * 小写扩展名
     */
    private String fileExt;

    /**
     * MIME 内容类型
     */
    private String contentType;

    /**
     * 文件字节大小
     */
    private Long fileSize;

    /**
     * 字符集名称（固定 UTF-8）
     */
    private String charset;

    /**
     * 纯文本正文内容
     */
    private String content;
}
