package io.github.atengk.solid.ext.document.service;

import io.github.atengk.boot.core.code.CommonResultCode;
import io.github.atengk.boot.core.exception.BusinessException;
import io.github.atengk.solid.common.spi.document.DocumentOperationType;
import io.github.atengk.solid.common.spi.document.DocumentRetentionPolicy;
import io.github.atengk.solid.ext.document.engine.DocumentParamsSanitizer;
import io.github.atengk.solid.ext.document.engine.PdfGovernancePipelineEngine;
import io.github.atengk.solid.ext.document.entity.ExtDocRecord;
import io.github.atengk.solid.ext.document.request.DocGovernDecryptRequest;
import io.github.atengk.solid.ext.document.request.DocGovernExecuteRequest;
import io.github.atengk.solid.ext.document.support.DocumentContextSupport;
import io.github.atengk.solid.ext.document.support.DocumentOperatorContext;
import io.github.atengk.solid.ext.document.vo.DocOperationResultVO;
import lombok.RequiredArgsConstructor;
import org.springframework.util.StringUtils;

import java.util.LinkedHashMap;
import java.util.Map;

/**
 * PDF 固定 6 步安全治理管道与独立高危去密编排服务（同时支持上传会话一步消费与既有记录二次治理）。
 *
 * @author Ateng
 * @since 2026-12-17
 */
@RequiredArgsConstructor
public class DocGovernService {

    private static final String PDF_MIME = "application/pdf";

    private final DocGovernUploadService uploadService;
    private final DocRecordService recordService;
    private final PdfGovernancePipelineEngine governanceEngine;

    /**
     * 执行固定 6 步安全保护治理管道并落盘只读归档台账（临时上传源执行后立即清除）。
     *
     * @param request  治理执行参数
     * @param operator 当前操作人上下文
     * @return 新建归档记录摘要视图
     */
    public DocOperationResultVO executeGovernance(
            DocGovernExecuteRequest request,
            DocumentOperatorContext operator
    ) {
        long startNanos = System.nanoTime();
        DocumentRetentionPolicy retentionPolicy = DocumentContextSupport.parseRetentionPolicyOrDefault(
                request.getRetentionPolicy()
        );
        recordService.assertPermanentAllowed(retentionPolicy, operator);

        String sourcePwd = request.getGovernance() != null ? request.getGovernance().sourcePassword() : null;
        SourceInput source = resolveSourceInput(request.getUploadToken(), request.getSourceRecordId(), sourcePwd, operator);
        try {
            PdfGovernancePipelineEngine.GovernedPdfResult result = governanceEngine.executeGovernancePipeline(
                    source.pdfBytes(),
                    request.getGovernance(),
                    operator.workTenantId(),
                    operator.userId(),
                    operator.username(),
                    operator.nickname(),
                    null
            );

            Map<String, Object> summary = new LinkedHashMap<>();
            summary.put("sourceRecordId", source.sourceRecordId());
            summary.put("governance", DocumentParamsSanitizer.summarizeGovernance(request.getGovernance()));

            long durationMs = (System.nanoTime() - startNanos) / 1_000_000L;
            String outName = buildOutputFilename(source.filename(), "_governed.pdf");
            ExtDocRecord record = recordService.persistArtifactAndRecord(new DocRecordService.ArtifactPersistSpec(
                    operator.workTenantId(),
                    operator.userId(),
                    operator.username(),
                    DocumentOperationType.PDF_GOVERN,
                    null,
                    null,
                    null,
                    null,
                    source.sourceRecordId(),
                    source.filename(),
                    source.sha256(),
                    (long) source.pdfBytes().length,
                    outName,
                    "pdf",
                    PDF_MIME,
                    result.pdfBytes(),
                    result.pageCount(),
                    retentionPolicy,
                    summary,
                    durationMs,
                    null,
                    request.getBizType(),
                    request.getBizNo()
            ));
            return DocRecordService.toOperationResultVO(record);
        } finally {
            if (source.tempObjectKey() != null) {
                uploadService.deleteTmpObjectQuietly(source.tempObjectKey());
            }
        }
    }

    /**
     * 独立高危 PDF 去密：校验源口令并移除保护导出明文 PDF，强制写入剥离口令后的审计台账记录。
     *
     * @param request  去密请求参数
     * @param operator 当前操作人上下文
     * @return 新建明文归档记录摘要视图
     */
    public DocOperationResultVO decryptPdf(DocGovernDecryptRequest request, DocumentOperatorContext operator) {
        long startNanos = System.nanoTime();
        DocumentRetentionPolicy retentionPolicy = DocumentContextSupport.parseRetentionPolicyOrDefault(
                request.getRetentionPolicy()
        );
        recordService.assertPermanentAllowed(retentionPolicy, operator);

        SourceInput source = resolveSourceInput(
                request.getUploadToken(), request.getSourceRecordId(), request.getSourcePassword(), operator
        );
        try {
            PdfGovernancePipelineEngine.GovernedPdfResult decrypted = governanceEngine.decryptPdf(
                    source.pdfBytes(), request.getSourcePassword()
            );

            Map<String, Object> summary = new LinkedHashMap<>();
            summary.put("sourceRecordId", source.sourceRecordId());
            summary.put("action", "DECRYPT");

            long durationMs = (System.nanoTime() - startNanos) / 1_000_000L;
            String outName = buildOutputFilename(source.filename(), "_decrypted.pdf");
            ExtDocRecord record = recordService.persistArtifactAndRecord(new DocRecordService.ArtifactPersistSpec(
                    operator.workTenantId(),
                    operator.userId(),
                    operator.username(),
                    DocumentOperationType.PDF_DECRYPT,
                    null,
                    null,
                    null,
                    null,
                    source.sourceRecordId(),
                    source.filename(),
                    source.sha256(),
                    (long) source.pdfBytes().length,
                    outName,
                    "pdf",
                    PDF_MIME,
                    decrypted.pdfBytes(),
                    decrypted.pageCount(),
                    retentionPolicy,
                    summary,
                    durationMs,
                    null,
                    request.getBizType(),
                    request.getBizNo()
            ));
            return DocRecordService.toOperationResultVO(record);
        } finally {
            if (source.tempObjectKey() != null) {
                uploadService.deleteTmpObjectQuietly(source.tempObjectKey());
            }
        }
    }

    private SourceInput resolveSourceInput(
            String uploadToken,
            Long sourceRecordId,
            String sourcePassword,
            DocumentOperatorContext operator
    ) {
        boolean hasToken = StringUtils.hasText(uploadToken);
        boolean hasRecord = sourceRecordId != null && sourceRecordId > 0L;
        if (hasToken == hasRecord) {
            throw new BusinessException(
                    CommonResultCode.BAD_REQUEST,
                    "必须且只能指定 uploadToken 或 sourceRecordId 其中之一作为输入源"
            );
        }
        if (hasToken) {
            DocGovernUploadService.ResolvedUploadPdf resolved = uploadService.consumeForGovernance(
                    operator, uploadToken.trim(), sourcePassword
            );
            return new SourceInput(resolved.objectKey(), null, resolved.filename(), resolved.sha256(), resolved.pdfBytes());
        }
        DocRecordService.SecondaryGovernanceSource secondary = recordService.loadPdfRecordForSecondaryGovernance(
                sourceRecordId, operator
        );
        return new SourceInput(null, secondary.recordId(), secondary.sourceFilename(), secondary.sourceSha256(), secondary.pdfBytes());
    }

    private static String buildOutputFilename(String original, String suffix) {
        String base = StringUtils.hasText(original) ? original.trim() : "document";
        if (base.toLowerCase().endsWith(".pdf")) {
            base = base.substring(0, base.length() - 4);
        }
        return base + suffix;
    }

    private record SourceInput(
            String tempObjectKey,
            Long sourceRecordId,
            String filename,
            String sha256,
            byte[] pdfBytes
    ) {
    }
}
