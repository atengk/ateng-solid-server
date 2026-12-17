package io.github.atengk.solid.ext.ai.enums;

import io.github.atengk.boot.ai.rag.parser.DocumentFormat;
import lombok.AllArgsConstructor;
import lombok.Getter;

import java.util.Locale;

/**
 * 知识库允许摄取的文档格式白名单枚举（严格限定 5 类格式；拒止旧版 .doc/.xls 及脚本文件）。
 *
 * @author Ateng
 * @since 2026-12-17
 */
@Getter
@AllArgsConstructor
public enum AiKbFileFormat {

    /**
     * PDF 文档
     */
    PDF("pdf", "application/pdf"),

    /**
     * Word OOXML 文档
     */
    DOCX("docx", "application/vnd.openxmlformats-officedocument.wordprocessingml.document"),

    /**
     * Excel OOXML 工作簿
     */
    XLSX("xlsx", "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet"),

    /**
     * UTF-8 纯文本文档
     */
    TXT("txt", "text/plain; charset=utf-8"),

    /**
     * UTF-8 Markdown 文档
     */
    MD("md", "text/markdown; charset=utf-8");

    /**
     * 规范小写文件扩展名（不含点号）
     */
    private final String extension;

    /**
     * 规范 MIME 类型
     */
    private final String contentType;

    /**
     * 根据扩展名解析白名单枚举（忽略大小写；不匹配返回 {@code null}）。
     *
     * @param extension 文件扩展名（可带前导点）
     * @return 格式枚举或 {@code null}
     */
    public static AiKbFileFormat fromExtension(String extension) {
        if (extension == null) {
            return null;
        }
        String normalized = extension.trim().toLowerCase(Locale.ROOT);
        if (normalized.startsWith(".")) {
            normalized = normalized.substring(1);
        }
        for (AiKbFileFormat format : values()) {
            if (format.extension.equals(normalized)) {
                return format;
            }
        }
        return null;
    }

    /**
     * 转换为 {@code ateng-boot-ai} 文档解析格式枚举。
     *
     * @return {@link DocumentFormat}
     */
    public DocumentFormat toDocumentFormat() {
        return switch (this) {
            case PDF -> DocumentFormat.PDF;
            case DOCX -> DocumentFormat.WORD;
            case XLSX -> DocumentFormat.EXCEL;
            case TXT -> DocumentFormat.TXT;
            case MD -> DocumentFormat.MARKDOWN;
        };
    }
}
