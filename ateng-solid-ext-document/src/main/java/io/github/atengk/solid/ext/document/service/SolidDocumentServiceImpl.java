package io.github.atengk.solid.ext.document.service;

import io.github.atengk.solid.common.spi.document.DocumentConvertCommand;
import io.github.atengk.solid.common.spi.document.DocumentGovernCommand;
import io.github.atengk.solid.common.spi.document.DocumentOperationResult;
import io.github.atengk.solid.common.spi.document.DocumentOperationType;
import io.github.atengk.solid.common.spi.document.DocumentOutputFormat;
import io.github.atengk.solid.common.spi.document.DocumentRenderCommand;
import io.github.atengk.solid.common.spi.document.DocumentRetentionPolicy;
import io.github.atengk.solid.common.spi.document.SolidDocumentService;
import io.github.atengk.solid.ext.document.engine.DocTemplateRenderEngine;
import io.github.atengk.solid.ext.document.engine.DocumentParamsSanitizer;
import io.github.atengk.solid.ext.document.engine.PdfGovernancePipelineEngine;
import io.github.atengk.solid.ext.document.entity.ExtDocRecord;
import io.github.atengk.solid.ext.document.entity.ExtDocTemplate;
import io.github.atengk.solid.ext.document.support.DocumentContextSupport;
import lombok.RequiredArgsConstructor;

import java.util.LinkedHashMap;
import java.util.Map;

/**
 * {@link SolidDocumentService} 公共纯 Java SPI 默认实现（供内核及工作流/业务扩展无耦合消费）。
 *
 * @author Ateng
 * @since 2026-12-17
 */
@RequiredArgsConstructor
public class SolidDocumentServiceImpl implements SolidDocumentService {

    private static final String PDF_MIME = "application/pdf";

    private final DocTemplateService templateService;
    private final DocTemplateRenderService templateRenderService;
    private final DocTemplateRenderEngine renderEngine;
    private final PdfGovernancePipelineEngine governanceEngine;
    private final DocRecordService recordService;

    @Override
    public boolean isEnabled() {
        return true;
    }

    @Override
    public boolean isPdfConvertAvailable() {
        return renderEngine.isPdfConvertAvailable();
    }

    @Override
    public DocumentOperationResult renderTemplate(DocumentRenderCommand command) {
        long startNanos = System.nanoTime();
        ExtDocTemplate template = templateService.resolveActiveTemplateByCode(command.tenantId(), command.templateCode());
        DocumentOutputFormat outputFormat = command.outputFormat() != null
                ? command.outputFormat()
                : DocumentOutputFormat.ORIGINAL;
        DocumentRetentionPolicy policy = command.retentionPolicy() != null
                ? command.retentionPolicy()
                : DocumentContextSupport.parseRetentionPolicyOrDefault(template.getDefaultRetentionPolicy());

        DocTemplateRenderService.RenderedArtifact rendered = templateRenderService.renderSingleDocument(
                template,
                command.variables(),
                command.sealBindings(),
                outputFormat,
                command.governance(),
                command.tenantId(),
                command.operatorUserId(),
                command.operatorUsername(),
                command.operatorUsername(),
                null
        );

        String filename = template.getTemplateCode() + "." + rendered.extension();
        boolean persist = !Boolean.FALSE.equals(command.persistRecord());
        byte[] returnBytes = Boolean.TRUE.equals(command.returnBytes()) ? rendered.bytes() : null;

        if (!persist) {
            return new DocumentOperationResult(
                    true, null, null, null, filename, rendered.contentType(),
                    rendered.bytes().length, DocumentContextSupport.sha256Hex(rendered.bytes()),
                    rendered.pageCount(), policy, returnBytes
            );
        }

        Map<String, Object> summary = new LinkedHashMap<>();
        summary.put("outputFormat", outputFormat.name());
        summary.put("variables", DocumentParamsSanitizer.sanitizeMap(command.variables()));
        summary.put("governance", DocumentParamsSanitizer.summarizeGovernance(command.governance()));

        long durationMs = (System.nanoTime() - startNanos) / 1_000_000L;
        ExtDocRecord record = recordService.persistArtifactAndRecord(new DocRecordService.ArtifactPersistSpec(
                command.tenantId(),
                command.operatorUserId(),
                command.operatorUsername(),
                DocumentOperationType.TEMPLATE_RENDER,
                template.getId(),
                template.getTemplateCode(),
                template.getTemplateName(),
                template.getTemplateRevision(),
                null,
                null,
                null,
                null,
                filename,
                rendered.extension(),
                rendered.contentType(),
                rendered.bytes(),
                rendered.pageCount(),
                policy,
                summary,
                durationMs,
                null,
                command.bizType(),
                command.bizNo()
        ));
        return new DocumentOperationResult(
                true, record.getId(), record.getRecordNo(), record.getArtifactObjectKey(),
                record.getArtifactFilename(), record.getArtifactContentType(),
                record.getArtifactFileSize(), record.getArtifactSha256(),
                record.getPageCount(), policy, returnBytes
        );
    }

    @Override
    public DocumentOperationResult governPdf(DocumentGovernCommand command) {
        long startNanos = System.nanoTime();
        DocumentRetentionPolicy policy = command.retentionPolicy() != null
                ? command.retentionPolicy()
                : DocumentRetentionPolicy.STANDARD;

        PdfGovernancePipelineEngine.GovernedPdfResult governed = governanceEngine.executeGovernancePipeline(
                command.sourcePdfBytes(),
                command.governance(),
                command.tenantId(),
                command.operatorUserId(),
                command.operatorUsername(),
                command.operatorUsername(),
                null
        );

        String filename = ensurePdfFilename(command.sourceFilename(), "governed.pdf");
        boolean persist = !Boolean.FALSE.equals(command.persistRecord());
        byte[] returnBytes = Boolean.TRUE.equals(command.returnBytes()) ? governed.pdfBytes() : null;

        if (!persist) {
            return new DocumentOperationResult(
                    true, null, null, null, filename, PDF_MIME,
                    governed.pdfBytes().length, DocumentContextSupport.sha256Hex(governed.pdfBytes()),
                    governed.pageCount(), policy, returnBytes
            );
        }

        Map<String, Object> summary = new LinkedHashMap<>();
        summary.put("governance", DocumentParamsSanitizer.summarizeGovernance(command.governance()));

        long durationMs = (System.nanoTime() - startNanos) / 1_000_000L;
        ExtDocRecord record = recordService.persistArtifactAndRecord(new DocRecordService.ArtifactPersistSpec(
                command.tenantId(),
                command.operatorUserId(),
                command.operatorUsername(),
                DocumentOperationType.PDF_GOVERN,
                null,
                null,
                null,
                null,
                null,
                command.sourceFilename(),
                DocumentContextSupport.sha256Hex(command.sourcePdfBytes()),
                command.sourcePdfBytes() != null ? (long) command.sourcePdfBytes().length : 0L,
                filename,
                "pdf",
                PDF_MIME,
                governed.pdfBytes(),
                governed.pageCount(),
                policy,
                summary,
                durationMs,
                null,
                command.bizType(),
                command.bizNo()
        ));
        return new DocumentOperationResult(
                true, record.getId(), record.getRecordNo(), record.getArtifactObjectKey(),
                record.getArtifactFilename(), record.getArtifactContentType(),
                record.getArtifactFileSize(), record.getArtifactSha256(),
                record.getPageCount(), policy, returnBytes
        );
    }

    @Override
    public DocumentOperationResult convertDocxToPdf(DocumentConvertCommand command) {
        if (!isPdfConvertAvailable()) {
            return DocumentOperationResult.unavailable();
        }
        long startNanos = System.nanoTime();
        DocumentRetentionPolicy policy = command.retentionPolicy() != null
                ? command.retentionPolicy()
                : DocumentRetentionPolicy.STANDARD;

        byte[] convertedPdf = renderEngine.convertDocxToPdf(command.sourceDocxBytes());
        PdfGovernancePipelineEngine.GovernedPdfResult governed = governanceEngine.executeGovernancePipeline(
                convertedPdf,
                command.governance(),
                command.tenantId(),
                command.operatorUserId(),
                command.operatorUsername(),
                command.operatorUsername(),
                null
        );

        String filename = replaceDocxExtensionWithPdf(command.sourceFilename());
        boolean persist = !Boolean.FALSE.equals(command.persistRecord());
        byte[] returnBytes = Boolean.TRUE.equals(command.returnBytes()) ? governed.pdfBytes() : null;

        if (!persist) {
            return new DocumentOperationResult(
                    true, null, null, null, filename, PDF_MIME,
                    governed.pdfBytes().length, DocumentContextSupport.sha256Hex(governed.pdfBytes()),
                    governed.pageCount(), policy, returnBytes
            );
        }

        Map<String, Object> summary = new LinkedHashMap<>();
        summary.put("governance", DocumentParamsSanitizer.summarizeGovernance(command.governance()));

        long durationMs = (System.nanoTime() - startNanos) / 1_000_000L;
        ExtDocRecord record = recordService.persistArtifactAndRecord(new DocRecordService.ArtifactPersistSpec(
                command.tenantId(),
                command.operatorUserId(),
                command.operatorUsername(),
                DocumentOperationType.DOCX_TO_PDF,
                null,
                null,
                null,
                null,
                null,
                command.sourceFilename(),
                DocumentContextSupport.sha256Hex(command.sourceDocxBytes()),
                command.sourceDocxBytes() != null ? (long) command.sourceDocxBytes().length : 0L,
                filename,
                "pdf",
                PDF_MIME,
                governed.pdfBytes(),
                governed.pageCount(),
                policy,
                summary,
                durationMs,
                null,
                command.bizType(),
                command.bizNo()
        ));
        return new DocumentOperationResult(
                true, record.getId(), record.getRecordNo(), record.getArtifactObjectKey(),
                record.getArtifactFilename(), record.getArtifactContentType(),
                record.getArtifactFileSize(), record.getArtifactSha256(),
                record.getPageCount(), policy, returnBytes
        );
    }

    private static String ensurePdfFilename(String raw, String fallback) {
        String name = DocumentContextSupport.trimToNull(raw);
        if (name == null) {
            return fallback;
        }
        return name.toLowerCase().endsWith(".pdf") ? name : name + ".pdf";
    }

    private static String replaceDocxExtensionWithPdf(String raw) {
        String name = DocumentContextSupport.trimToNull(raw);
        if (name == null) {
            return "converted.pdf";
        }
        if (name.toLowerCase().endsWith(".docx")) {
            return name.substring(0, name.length() - 5) + ".pdf";
        }
        return ensurePdfFilename(name, "converted.pdf");
    }
}
