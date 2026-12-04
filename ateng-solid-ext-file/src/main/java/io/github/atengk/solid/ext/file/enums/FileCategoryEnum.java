package io.github.atengk.solid.ext.file.enums;

import io.github.atengk.boot.core.annotation.EnumAlias;
import io.github.atengk.boot.core.enums.IBaseEnum;
import lombok.AllArgsConstructor;
import lombok.Getter;

import java.util.Locale;
import java.util.Set;

/**
 * 附件分类静态枚举（{@code fileCategory}），用于列表归类展示与按分类检索。
 *
 * @author Ateng
 * @since 2026-12-04
 */
@Getter
@AllArgsConstructor
@EnumAlias("fileCategory")
public enum FileCategoryEnum implements IBaseEnum<String> {

    /**
     * 图片类附件
     */
    IMAGE("IMAGE", "图片"),

    /**
     * 办公与 PDF 文档
     */
    DOCUMENT("DOCUMENT", "文档"),

    /**
     * 可在线纯文本预览的文本文件
     */
    TEXT("TEXT", "纯文本"),

    /**
     * 归档压缩包
     */
    ARCHIVE("ARCHIVE", "压缩包"),

    /**
     * 其他格式文件
     */
    OTHER("OTHER", "其他");

    private static final Set<String> IMAGE_EXTS = Set.of("jpg", "jpeg", "png", "gif", "webp", "bmp");
    private static final Set<String> DOCUMENT_EXTS = Set.of("pdf", "doc", "docx", "xls", "xlsx", "ppt", "pptx");
    private static final Set<String> TEXT_EXTS = Set.of("txt", "csv", "md", "json");
    private static final Set<String> ARCHIVE_EXTS = Set.of("zip", "gz", "tar", "7z");

    /**
     * 分类编码
     */
    private final String code;

    /**
     * 分类中文名称
     */
    private final String label;

    /**
     * 根据规范化扩展名推导文件分类。
     *
     * @param extension 小写文件扩展名（不含前导点）
     * @return 对应 {@link FileCategoryEnum}
     */
    public static FileCategoryEnum fromExtension(String extension) {
        if (extension == null) {
            return OTHER;
        }
        String normalized = extension.trim().toLowerCase(Locale.ROOT);
        if (IMAGE_EXTS.contains(normalized)) {
            return IMAGE;
        }
        if (DOCUMENT_EXTS.contains(normalized)) {
            return DOCUMENT;
        }
        if (TEXT_EXTS.contains(normalized)) {
            return TEXT;
        }
        if (ARCHIVE_EXTS.contains(normalized)) {
            return ARCHIVE;
        }
        return OTHER;
    }
}
