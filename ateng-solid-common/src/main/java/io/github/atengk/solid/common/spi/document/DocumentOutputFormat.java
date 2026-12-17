package io.github.atengk.solid.common.spi.document;

/**
 * 模板套打输出格式（不实现 {@code IBaseEnum} 以避免暴露至内核枚举接口）。
 *
 * @author Ateng
 * @since 2026-12-17
 */
public enum DocumentOutputFormat {

    /**
     * 保持模板原始格式输出（.docx 或 .pdf）
     */
    ORIGINAL,

    /**
     * 统一输出为 PDF（.docx 模板须依赖已启用的外置 Gotenberg 转换）
     */
    PDF
}
