package io.github.atengk.solid.common.spi.document;

/**
 * 文档模板源格式类型（与具体操作正交，不实现 {@code IBaseEnum} 以避免暴露至内核枚举接口）。
 *
 * @author Ateng
 * @since 2026-12-17
 */
public enum DocumentTemplateType {

    /**
     * Word OOXML 模板（.docx）
     */
    WORD_DOCX,

    /**
     * PDF AcroForm 表单模板（.pdf）
     */
    PDF_FORM
}
