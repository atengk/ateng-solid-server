package io.github.atengk.solid.common.spi.document;

/**
 * {@link SolidDocumentService} 的无害空操作兜底实现。
 * <p>
 * 当 {@code ateng-solid-ext-document} 未装配、停用或被脚手架物理裁剪时自动生效，
 * 保障上游业务调用静默返回不可用结果且不抛异常。
 * </p>
 *
 * @author Ateng
 * @since 2026-12-17
 */
public class NoopSolidDocumentService implements SolidDocumentService {

    @Override
    public boolean isEnabled() {
        return false;
    }

    @Override
    public boolean isPdfConvertAvailable() {
        return false;
    }

    @Override
    public DocumentOperationResult renderTemplate(DocumentRenderCommand command) {
        return DocumentOperationResult.unavailable();
    }

    @Override
    public DocumentOperationResult governPdf(DocumentGovernCommand command) {
        return DocumentOperationResult.unavailable();
    }

    @Override
    public DocumentOperationResult convertDocxToPdf(DocumentConvertCommand command) {
        return DocumentOperationResult.unavailable();
    }
}
