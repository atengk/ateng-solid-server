package io.github.atengk.solid.common.spi.document;

/**
 * 面向核心域与行业扩展（如工作流归档成文、业务单据导出）开放的纯 Java 文档服务口 SPI。
 * <p>
 * 保持纯 Java 零文档引擎、零 Servlet 与零持久层依赖；在 {@code ext-document} 未启用或被物理裁剪时，
 * 默认由 {@link NoopSolidDocumentService} 安全兜底并返回不可用标识。
 * </p>
 *
 * @author Ateng
 * @since 2026-12-17
 */
public interface SolidDocumentService {

    /**
     * 指示当前运行时文档扩展服务是否已启用可用。
     *
     * @return {@code true} 表示可用，默认 {@code false}
     */
    default boolean isEnabled() {
        return false;
    }

    /**
     * 指示当前运行时 Word 转 PDF 转换能力（Gotenberg）是否就绪可用。
     *
     * @return {@code true} 表示可用，默认 {@code false}
     */
    default boolean isPdfConvertAvailable() {
        return false;
    }

    /**
     * 根据模板编码执行套打渲染，并按需转 PDF、叠加保护治理与归档落盘。
     *
     * @param command 模板套打渲染指令
     * @return 操作结果；扩展不可用时返回 {@link DocumentOperationResult#unavailable()}
     */
    DocumentOperationResult renderTemplate(DocumentRenderCommand command);

    /**
     * 按固定安全治理组合管线对输入 PDF 执行展平、涂黑、视觉盖章、水印或加密。
     *
     * @param command PDF 治理指令
     * @return 操作结果；扩展不可用时返回 {@link DocumentOperationResult#unavailable()}
     */
    DocumentOperationResult governPdf(DocumentGovernCommand command);

    /**
     * 将 Word（.docx）文档转换为 PDF，并按需叠加固定安全治理保护。
     *
     * @param command Word 转 PDF 指令
     * @return 操作结果；扩展或转换器不可用时返回 {@link DocumentOperationResult#unavailable()}
     */
    DocumentOperationResult convertDocxToPdf(DocumentConvertCommand command);
}
