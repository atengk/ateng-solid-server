package io.github.atengk.solid.ext.document.service;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.github.atengk.boot.core.exception.BusinessException;
import io.github.atengk.solid.common.spi.document.DocumentGovernanceSpec;
import io.github.atengk.solid.common.spi.document.DocumentOperationType;
import io.github.atengk.solid.common.spi.document.DocumentOutputFormat;
import io.github.atengk.solid.common.spi.document.DocumentRetentionPolicy;
import io.github.atengk.solid.common.spi.document.DocumentTemplateType;
import io.github.atengk.solid.common.spi.task.AsyncTaskSubmitCommand;
import io.github.atengk.solid.common.spi.task.SolidAsyncTaskSubmitter;
import io.github.atengk.solid.ext.document.engine.BatchDataSpreadsheetParser;
import io.github.atengk.solid.ext.document.engine.DocTemplateRenderEngine;
import io.github.atengk.solid.ext.document.engine.DocumentParamsSanitizer;
import io.github.atengk.solid.ext.document.engine.PdfGovernancePipelineEngine;
import io.github.atengk.solid.ext.document.entity.ExtDocRecord;
import io.github.atengk.solid.ext.document.entity.ExtDocTemplate;
import io.github.atengk.solid.ext.document.enums.ExtDocumentResultCode;
import io.github.atengk.solid.ext.document.model.DocTemplateFieldSchema;
import io.github.atengk.solid.ext.document.properties.SolidExtDocumentProperties;
import io.github.atengk.solid.ext.document.request.DocBatchRenderRequest;
import io.github.atengk.solid.ext.document.request.DocTemplateRenderRequest;
import io.github.atengk.solid.ext.document.support.DocumentContextSupport;
import io.github.atengk.solid.ext.document.support.DocumentFieldSchemaSupport;
import io.github.atengk.solid.ext.document.support.DocumentOperatorContext;
import io.github.atengk.solid.ext.document.vo.DocBatchRenderResultVO;
import io.github.atengk.solid.ext.document.vo.DocOperationResultVO;
import lombok.RequiredArgsConstructor;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.util.CollectionUtils;
import org.springframework.util.StringUtils;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.BiConsumer;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

/**
 * 模板单份套打渲染与同步（{@code <= 20}）/异步（{@code <= 200} 禁口令）批量套打编排服务。
 *
 * @author Ateng
 * @since 2026-12-17
 */
@RequiredArgsConstructor
public class DocTemplateRenderService {

    public static final String ASYNC_BATCH_TASK_CODE = "ext_doc_batch_render";

    private static final String DOCX_MIME = "application/vnd.openxmlformats-officedocument.wordprocessingml.document";
    private static final String PDF_MIME = "application/pdf";
    private static final String ZIP_MIME = "application/zip";

    private final SolidExtDocumentProperties properties;
    private final DocTemplateService templateService;
    private final DocumentFieldSchemaSupport fieldSchemaSupport;
    private final DocTemplateRenderEngine renderEngine;
    private final PdfGovernancePipelineEngine governanceEngine;
    private final DocRecordService recordService;
    private final ObjectMapper objectMapper;
    private final ObjectProvider<SolidAsyncTaskSubmitter> asyncTaskSubmitterProvider;

    /**
     * 执行单份模板试渲染或正式套打（支持可选 Gotenberg 一步转 PDF 并叠加 6 步安全治理管道）。
     *
     * @param templateId 模板主键
     * @param request    渲染请求参数
     * @param operator   当前操作人上下文
     * @return 渲染结果与台账摘要
     */
    public DocOperationResultVO renderTemplate(
            Long templateId,
            DocTemplateRenderRequest request,
            DocumentOperatorContext operator
    ) {
        long startNanos = System.nanoTime();
        ExtDocTemplate template = templateService.requireActiveTemplateById(operator.workTenantId(), templateId);
        boolean isTrial = Boolean.TRUE.equals(request.getTrial());
        DocumentRetentionPolicy retentionPolicy = isTrial
                ? DocumentRetentionPolicy.TRIAL_TEMP
                : resolveRetentionPolicy(request.getRetentionPolicy(), template.getDefaultRetentionPolicy());
        recordService.assertPermanentAllowed(retentionPolicy, operator);

        DocumentOutputFormat outputFormat = request.getOutputFormat() != null
                ? request.getOutputFormat()
                : DocumentOutputFormat.ORIGINAL;

        RenderedArtifact rendered = renderSingleDocument(
                template,
                request.getVariables(),
                request.getSealBindings(),
                outputFormat,
                request.getGovernance(),
                operator.workTenantId(),
                operator.userId(),
                operator.username(),
                operator.nickname(),
                null
        );

        Map<String, Object> summary = new LinkedHashMap<>();
        summary.put("trial", isTrial);
        summary.put("outputFormat", outputFormat.name());
        summary.put("variables", DocumentParamsSanitizer.sanitizeMap(request.getVariables()));
        summary.put("governance", DocumentParamsSanitizer.summarizeGovernance(request.getGovernance()));

        long durationMs = (System.nanoTime() - startNanos) / 1_000_000L;
        ExtDocRecord record = recordService.persistArtifactAndRecord(new DocRecordService.ArtifactPersistSpec(
                operator.workTenantId(),
                operator.userId(),
                operator.username(),
                isTrial ? DocumentOperationType.TEMPLATE_TRIAL : DocumentOperationType.TEMPLATE_RENDER,
                template.getId(),
                template.getTemplateCode(),
                template.getTemplateName(),
                template.getTemplateRevision(),
                null,
                null,
                null,
                null,
                template.getTemplateCode() + "." + rendered.extension(),
                rendered.extension(),
                rendered.contentType(),
                rendered.bytes(),
                rendered.pageCount(),
                retentionPolicy,
                summary,
                durationMs,
                null,
                request.getBizType(),
                request.getBizNo()
        ));
        return DocRecordService.toOperationResultVO(record);
    }

    /**
     * 基于 JSON 行数组执行批量套打打包 ZIP（自动在同步 {@code <= 20} 与异步 {@code <= 200} 之间路由）。
     *
     * @param templateId 模板主键
     * @param request    批量渲染请求
     * @param operator   当前操作人上下文
     * @return 批量处理回执
     */
    public DocBatchRenderResultVO batchRenderJson(
            Long templateId,
            DocBatchRenderRequest request,
            DocumentOperatorContext operator
    ) {
        return executeBatchRender(
                templateId,
                request.getRows(),
                request.getSealBindings(),
                request.getOutputFormat(),
                request.getGovernance(),
                request.getRetentionPolicy(),
                request.getAsync(),
                request.getBizType(),
                request.getBizNo(),
                operator
        );
    }

    /**
     * 基于上传的 {@code .xlsx}（Fesod）或 UTF-8 {@code .csv} 数据文件执行批量套打打包 ZIP。
     *
     * @param templateId       模板主键
     * @param fileBytes        表格文件字节数组
     * @param originalFilename 原始文件名
     * @param outputFormat     输出格式
     * @param retentionPolicy  保留策略
     * @param async            是否优先异步提交
     * @param sealBindings     共享印章绑定
     * @param bizType          关联业务域标签
     * @param bizNo            关联业务单据号
     * @param operator         当前操作人上下文
     * @return 批量处理回执
     */
    public DocBatchRenderResultVO batchRenderFile(
            Long templateId,
            byte[] fileBytes,
            String originalFilename,
            DocumentOutputFormat outputFormat,
            String retentionPolicy,
            Boolean async,
            Map<String, Long> sealBindings,
            String bizType,
            String bizNo,
            DocumentOperatorContext operator
    ) {
        int maxAllowed = isAsyncTaskSubmitterAvailable()
                ? properties.getAsyncBatchMaxCount()
                : properties.getSyncBatchMaxCount();
        List<Map<String, Object>> rows = BatchDataSpreadsheetParser.parseRows(fileBytes, originalFilename, maxAllowed);
        return executeBatchRender(
                templateId,
                rows,
                sealBindings,
                outputFormat,
                null,
                retentionPolicy,
                async,
                bizType,
                bizNo,
                operator
        );
    }

    /**
     * 将多行数据批量套打并流式写入 UTF-8 ZIP 输出流（供同步批量与异步处理器共享零重复逻辑）。
     *
     * @param workTenantId     工作租户主键
     * @param operatorUserId   操作人用户主键
     * @param operatorUsername 操作人账号名
     * @param operatorNickname 操作人昵称
     * @param templateId       模板主键
     * @param rows             渲染变量行列表
     * @param sealBindings     共享印章绑定映射
     * @param outputFormat     输出格式
     * @param governance       可选治理参数
     * @param zipOut           ZIP 目标输出流
     * @param cancelCheck      可选取消检测回调
     * @param progressCallback 可选进度回调（已处理数，总份数）
     * @throws IOException 写入 ZIP 流失败时抛出
     */
    public void executeBatchRenderToZipStream(
            Long workTenantId,
            Long operatorUserId,
            String operatorUsername,
            String operatorNickname,
            Long templateId,
            List<Map<String, Object>> rows,
            Map<String, Long> sealBindings,
            DocumentOutputFormat outputFormat,
            DocumentGovernanceSpec governance,
            OutputStream zipOut,
            Runnable cancelCheck,
            BiConsumer<Integer, Integer> progressCallback
    ) throws IOException {
        ExtDocTemplate template = templateService.requireActiveTemplateById(workTenantId, templateId);
        byte[] templateBytes = templateService.loadTemplateBytes(template);
        List<DocTemplateFieldSchema> schema = fieldSchemaSupport.deserializeSchema(template.getFieldSchemaJson());
        DocumentOutputFormat resolvedFormat = outputFormat != null ? outputFormat : DocumentOutputFormat.ORIGINAL;
        int total = rows.size();

        try (ZipOutputStream zos = new ZipOutputStream(zipOut, StandardCharsets.UTF_8)) {
            for (int i = 0; i < total; i++) {
                if (cancelCheck != null) {
                    cancelCheck.run();
                }
                Map<String, Object> row = rows.get(i);
                RenderedArtifact single = renderSingleDocumentFromBytes(
                        template,
                        templateBytes,
                        schema,
                        row,
                        sealBindings,
                        resolvedFormat,
                        governance,
                        workTenantId,
                        operatorUserId,
                        operatorUsername,
                        operatorNickname,
                        null
                );
                String entryName = String.format("%03d_%s.%s", i + 1, template.getTemplateCode(), single.extension());
                zos.putNextEntry(new ZipEntry(entryName));
                zos.write(single.bytes());
                zos.closeEntry();
                if (progressCallback != null) {
                    progressCallback.accept(i + 1, total);
                }
            }
            zos.finish();
        }
    }

    /**
     * 基于已知模板、已加载模板字节和元数据渲染单个文档（供 {@code SolidDocumentServiceImpl} 复用）。
     */
    public RenderedArtifact renderSingleDocument(
            ExtDocTemplate template,
            Map<String, Object> variables,
            Map<String, Long> sealBindings,
            DocumentOutputFormat outputFormat,
            DocumentGovernanceSpec governance,
            Long workTenantId,
            Long operatorUserId,
            String operatorUsername,
            String operatorNickname,
            String traceId
    ) {
        byte[] templateBytes = templateService.loadTemplateBytes(template);
        List<DocTemplateFieldSchema> schema = fieldSchemaSupport.deserializeSchema(template.getFieldSchemaJson());
        return renderSingleDocumentFromBytes(
                template,
                templateBytes,
                schema,
                variables,
                sealBindings,
                outputFormat,
                governance,
                workTenantId,
                operatorUserId,
                operatorUsername,
                operatorNickname,
                traceId
        );
    }

    private DocBatchRenderResultVO executeBatchRender(
            Long templateId,
            List<Map<String, Object>> rows,
            Map<String, Long> sealBindings,
            DocumentOutputFormat outputFormat,
            DocumentGovernanceSpec governance,
            String rawRetentionPolicy,
            Boolean asyncRequested,
            String bizType,
            String bizNo,
            DocumentOperatorContext operator
    ) {
        if (CollectionUtils.isEmpty(rows)) {
            throw new BusinessException(ExtDocumentResultCode.DOC_BATCH_COUNT_EXCEEDED, "批量套打数据行不能为空");
        }
        ExtDocTemplate template = templateService.requireActiveTemplateById(operator.workTenantId(), templateId);
        DocumentRetentionPolicy retentionPolicy = resolveRetentionPolicy(
                rawRetentionPolicy, template.getDefaultRetentionPolicy()
        );
        recordService.assertPermanentAllowed(retentionPolicy, operator);

        int count = rows.size();
        int syncMax = Math.max(1, properties.getSyncBatchMaxCount());
        int asyncMax = Math.max(syncMax, properties.getAsyncBatchMaxCount());
        boolean asyncAvailable = isAsyncTaskSubmitterAvailable();
        boolean useAsync = asyncAvailable && (Boolean.TRUE.equals(asyncRequested) || count > syncMax);

        if (useAsync) {
            if (count > asyncMax) {
                throw new BusinessException(
                        ExtDocumentResultCode.DOC_BATCH_COUNT_EXCEEDED,
                        "异步批量套打份数超出上限（最多 " + asyncMax + " 份）"
                );
            }
            if (DocumentParamsSanitizer.containsAnyPassword(governance)) {
                throw new BusinessException(ExtDocumentResultCode.DOC_ASYNC_BATCH_PASSWORD_FORBIDDEN);
            }
            for (Map<String, Object> row : rows) {
                if (DocumentParamsSanitizer.containsAnyPasswordKey(row)) {
                    throw new BusinessException(ExtDocumentResultCode.DOC_ASYNC_BATCH_PASSWORD_FORBIDDEN);
                }
            }
            String paramsJson = serializeAsyncParams(
                    template.getId(), template.getTemplateCode(), rows, sealBindings, outputFormat, retentionPolicy
            );
            SolidAsyncTaskSubmitter submitter = asyncTaskSubmitterProvider.getIfAvailable();
            Long taskId = submitter.submit(new AsyncTaskSubmitCommand(
                    operator.workTenantId(),
                    operator.userId(),
                    operator.username(),
                    operator.ownerTenantId(),
                    operator.superAdmin(),
                    ASYNC_BATCH_TASK_CODE,
                    "批量套打：" + template.getTemplateName() + "（" + count + " 份）",
                    paramsJson,
                    null,
                    null,
                    0L
            ));
            return DocBatchRenderResultVO.builder()
                    .asyncSubmitted(true)
                    .asyncTaskId(taskId)
                    .totalCount(count)
                    .build();
        }

        if (count > syncMax) {
            throw new BusinessException(
                    ExtDocumentResultCode.DOC_BATCH_COUNT_EXCEEDED,
                    "同步批量套打份数超出上限（最多 " + syncMax + " 份）"
            );
        }

        long startNanos = System.nanoTime();
        ByteArrayOutputStream zipBuffer = new ByteArrayOutputStream();
        try {
            executeBatchRenderToZipStream(
                    operator.workTenantId(),
                    operator.userId(),
                    operator.username(),
                    operator.nickname(),
                    template.getId(),
                    rows,
                    sealBindings,
                    outputFormat,
                    governance,
                    zipBuffer,
                    null,
                    null
            );
        } catch (IOException ex) {
            throw new BusinessException(ExtDocumentResultCode.DOC_TEMPLATE_FILE_INVALID, "批量套打打包 ZIP 失败", ex);
        }

        Map<String, Object> summary = new LinkedHashMap<>();
        summary.put("rowCount", count);
        summary.put("outputFormat", outputFormat != null ? outputFormat.name() : DocumentOutputFormat.ORIGINAL.name());
        summary.put("governance", DocumentParamsSanitizer.summarizeGovernance(governance));

        long durationMs = (System.nanoTime() - startNanos) / 1_000_000L;
        ExtDocRecord record = recordService.persistArtifactAndRecord(new DocRecordService.ArtifactPersistSpec(
                operator.workTenantId(),
                operator.userId(),
                operator.username(),
                DocumentOperationType.BATCH_RENDER,
                template.getId(),
                template.getTemplateCode(),
                template.getTemplateName(),
                template.getTemplateRevision(),
                null,
                null,
                null,
                null,
                template.getTemplateCode() + "_batch_" + count + ".zip",
                "zip",
                ZIP_MIME,
                zipBuffer.toByteArray(),
                0,
                retentionPolicy,
                summary,
                durationMs,
                null,
                bizType,
                bizNo
        ));
        return DocBatchRenderResultVO.builder()
                .asyncSubmitted(false)
                .totalCount(count)
                .record(DocRecordService.toOperationResultVO(record))
                .build();
    }

    private RenderedArtifact renderSingleDocumentFromBytes(
            ExtDocTemplate template,
            byte[] templateBytes,
            List<DocTemplateFieldSchema> schema,
            Map<String, Object> variables,
            Map<String, Long> sealBindings,
            DocumentOutputFormat outputFormat,
            DocumentGovernanceSpec governance,
            Long workTenantId,
            Long operatorUserId,
            String operatorUsername,
            String operatorNickname,
            String traceId
    ) {
        DocumentTemplateType tplType = DocumentContextSupport.parseTemplateTypeStrict(template.getTemplateType());
        if (tplType == DocumentTemplateType.WORD_DOCX) {
            byte[] docxBytes = renderEngine.renderWordDocx(
                    templateBytes, schema, variables, sealBindings, workTenantId, operatorUserId
            );
            if (outputFormat == DocumentOutputFormat.PDF) {
                byte[] pdfBytes = renderEngine.convertDocxToPdf(docxBytes);
                PdfGovernancePipelineEngine.GovernedPdfResult governed = governanceEngine.executeGovernancePipeline(
                        pdfBytes, governance, workTenantId, operatorUserId, operatorUsername, operatorNickname, traceId
                );
                return new RenderedArtifact(governed.pdfBytes(), "pdf", PDF_MIME, governed.pageCount());
            }
            return new RenderedArtifact(docxBytes, "docx", DOCX_MIME, 0);
        }

        byte[] filledPdf = renderEngine.renderPdfForm(templateBytes, variables);
        PdfGovernancePipelineEngine.GovernedPdfResult governed = governanceEngine.executeGovernancePipeline(
                filledPdf, governance, workTenantId, operatorUserId, operatorUsername, operatorNickname, traceId
        );
        return new RenderedArtifact(governed.pdfBytes(), "pdf", PDF_MIME, governed.pageCount());
    }

    private boolean isAsyncTaskSubmitterAvailable() {
        SolidAsyncTaskSubmitter submitter = asyncTaskSubmitterProvider != null
                ? asyncTaskSubmitterProvider.getIfAvailable()
                : null;
        return submitter != null && submitter.isAvailable();
    }

    private String serializeAsyncParams(
            Long templateId,
            String templateCode,
            List<Map<String, Object>> rows,
            Map<String, Long> sealBindings,
            DocumentOutputFormat outputFormat,
            DocumentRetentionPolicy retentionPolicy
    ) {
        Map<String, Object> payload = new LinkedHashMap<>();
        payload.put("templateId", templateId);
        payload.put("templateCode", templateCode);
        payload.put("rows", rows);
        payload.put("sealBindings", sealBindings != null ? sealBindings : Map.of());
        payload.put("outputFormat", outputFormat != null ? outputFormat.name() : DocumentOutputFormat.ORIGINAL.name());
        payload.put("retentionPolicy", retentionPolicy.name());
        try {
            return objectMapper.writeValueAsString(payload);
        } catch (JsonProcessingException ex) {
            throw new BusinessException(ExtDocumentResultCode.DOC_TEMPLATE_SCHEMA_INVALID, "序列化异步批量参数失败", ex);
        }
    }

    private static DocumentRetentionPolicy resolveRetentionPolicy(String requested, String templateDefault) {
        if (StringUtils.hasText(requested)) {
            return DocumentContextSupport.parseRetentionPolicyOrDefault(requested);
        }
        return DocumentContextSupport.parseRetentionPolicyOrDefault(templateDefault);
    }

    /**
     * 单份模板渲染产物载体。
     *
     * @param bytes       输出字节数组
     * @param extension   真实小写扩展名（docx / pdf）
     * @param contentType 规范 MIME 类型
     * @param pageCount   PDF 页数（docx 为 0）
     */
    public record RenderedArtifact(byte[] bytes, String extension, String contentType, int pageCount) {
    }
}
