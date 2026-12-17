package io.github.atengk.solid.common.spi.document;

/**
 * 文档处理与治理操作台账分类（不实现 {@code IBaseEnum} 以避免暴露至内核枚举接口）。
 *
 * @author Ateng
 * @since 2026-12-17
 */
public enum DocumentOperationType {

    /**
     * 模板正式套打
     */
    TEMPLATE_RENDER,

    /**
     * 模板在线试渲染
     */
    TEMPLATE_TRIAL,

    /**
     * 批量模板套打打包
     */
    BATCH_RENDER,

    /**
     * Word 转 PDF
     */
    DOCX_TO_PDF,

    /**
     * PDF 固定安全管线保护治理
     */
    PDF_GOVERN,

    /**
     * PDF 高危去密输出明文
     */
    PDF_DECRYPT
}
