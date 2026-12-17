package io.github.atengk.solid.ext.document.service;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.github.atengk.boot.core.code.CommonResultCode;
import io.github.atengk.boot.core.context.TenantContextHolder;
import io.github.atengk.boot.core.exception.BusinessException;
import io.github.atengk.boot.core.model.PageResult;
import io.github.atengk.boot.storage.exception.StorageException;
import io.github.atengk.boot.storage.model.PresignedDownloadRequest;
import io.github.atengk.boot.storage.model.PresignedUrl;
import io.github.atengk.boot.storage.model.StorageUploadRequest;
import io.github.atengk.boot.storage.template.StorageOperations;
import io.github.atengk.solid.common.constant.SolidConstants;
import io.github.atengk.solid.common.spi.document.DocumentOperationType;
import io.github.atengk.solid.common.spi.document.DocumentRetentionPolicy;
import io.github.atengk.solid.ext.document.engine.DocumentParamsSanitizer;
import io.github.atengk.solid.ext.document.engine.PdfGovernancePipelineEngine;
import io.github.atengk.solid.ext.document.entity.ExtDocRecord;
import io.github.atengk.solid.ext.document.enums.ExtDocumentResultCode;
import io.github.atengk.solid.ext.document.mapper.ExtDocRecordMapper;
import io.github.atengk.solid.ext.document.properties.SolidExtDocumentProperties;
import io.github.atengk.solid.ext.document.request.DocRecordPageQuery;
import io.github.atengk.solid.ext.document.support.DocumentContextSupport;
import io.github.atengk.solid.ext.document.support.DocumentObjectKeySupport;
import io.github.atengk.solid.ext.document.support.DocumentOperatorContext;
import io.github.atengk.solid.ext.document.vo.DocOperationResultVO;
import io.github.atengk.solid.ext.document.vo.DocRecordDetailVO;
import io.github.atengk.solid.ext.document.vo.DocRecordDownloadUrlVO;
import io.github.atengk.solid.ext.document.vo.DocRecordPageItemVO;
import io.github.atengk.solid.system.api.dto.ActorExecutionCheckDTO;
import io.github.atengk.solid.system.api.service.RemotePermissionService;
import lombok.RequiredArgsConstructor;
import org.slf4j.MDC;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.util.CollectionUtils;
import org.springframework.util.StringUtils;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.Collections;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;

/**
 * 文档生成与治理只读不可篡改归档台账、零凭据预览流、单页定位图与 5m 短链下载服务。
 *
 * @author Ateng
 * @since 2026-12-17
 */
@RequiredArgsConstructor
public class DocRecordService {

    public static final String PERM_LIST_ALL = "ext:document:record:list-all";
    public static final String PERM_DOWNLOAD_ANY = "ext:document:record:download-any";
    public static final String PERM_PERMANENT = "ext:document:record:permanent";

    private static final String PDF_MIME = "application/pdf";
    private static final ZoneId SHANGHAI_ZONE = ZoneId.of("Asia/Shanghai");
    private static final DateTimeFormatter RECORD_NO_TIME_FMT = DateTimeFormatter.ofPattern("yyyyMMddHHmmss");

    private final ExtDocRecordMapper recordMapper;
    private final SolidExtDocumentProperties properties;
    private final PdfGovernancePipelineEngine governanceEngine;
    private final ObjectMapper objectMapper;
    private final ObjectProvider<StorageOperations> storageOperationsProvider;
    private final ObjectProvider<RemotePermissionService> remotePermissionServiceProvider;
    private final Clock clock;

    /**
     * 校验操作人是否有权指定 {@code PERMANENT} 永久归档保留策略（缺少授权抛出 {@code 124022}）。
     *
     * @param policy   目标保留策略
     * @param operator 当前操作人上下文
     */
    public void assertPermanentAllowed(DocumentRetentionPolicy policy, DocumentOperatorContext operator) {
        if (policy != DocumentRetentionPolicy.PERMANENT) {
            return;
        }
        if (!hasPermission(operator, PERM_PERMANENT)) {
            throw new BusinessException(ExtDocumentResultCode.DOC_PERMANENT_ARCHIVE_FORBIDDEN);
        }
    }

    /**
     * 上传产物至对应 6 分层对象键前缀并写入只读不可篡改归档台账行。
     *
     * @param spec 台账写入描述
     * @return 新建台账实体
     */
    public ExtDocRecord persistArtifactAndRecord(ArtifactPersistSpec spec) {
        long tenantId = spec.tenantId() != null ? spec.tenantId() : SolidConstants.PLATFORM_TENANT_ID;
        DocumentRetentionPolicy policy = spec.retentionPolicy() != null
                ? spec.retentionPolicy()
                : DocumentRetentionPolicy.STANDARD;
        LocalDateTime now = LocalDateTime.now(clock.withZone(SHANGHAI_ZONE));
        LocalDate partitionDate = now.toLocalDate();

        String objectKey = DocumentObjectKeySupport.artifactKey(policy, tenantId, partitionDate, spec.fileExtension());
        byte[] content = spec.content() != null ? spec.content() : new byte[0];

        StorageOperations storage = requireStorageOperations();
        try {
            StorageUploadRequest req = StorageUploadRequest.builder()
                    .path(objectKey)
                    .inputStream(new ByteArrayInputStream(content))
                    .contentType(spec.contentType())
                    .size(content.length)
                    .publicRead(false)
                    .overwrite(true)
                    .build();
            storage.upload(req);
        } catch (StorageException ex) {
            throw new BusinessException(CommonResultCode.SERVICE_UNAVAILABLE, "保存文档产物至对象存储失败", ex);
        }

        ExtDocRecord record = new ExtDocRecord();
        record.setTenantId(tenantId);
        record.setRecordNo(generateRecordNo(now));
        record.setBizType(DocumentContextSupport.trimToNull(spec.bizType()));
        record.setBizNo(DocumentContextSupport.trimToNull(spec.bizNo()));
        record.setOperationType(spec.operationType().name());
        record.setTemplateId(spec.templateId());
        record.setTemplateCode(DocumentContextSupport.trimToNull(spec.templateCode()));
        record.setTemplateName(DocumentContextSupport.trimToNull(spec.templateName()));
        record.setTemplateRevision(spec.templateRevision());
        record.setSourceRecordId(spec.sourceRecordId());
        record.setOperatorUserId(spec.operatorUserId() != null ? spec.operatorUserId() : 0L);
        record.setOperatorUsername(StringUtils.hasText(spec.operatorUsername()) ? spec.operatorUsername() : "SYSTEM");
        record.setSourceFilename(DocumentContextSupport.trimToNull(spec.sourceFilename()));
        record.setSourceSha256(DocumentContextSupport.trimToNull(spec.sourceSha256()));
        record.setSourceFileSize(spec.sourceFileSize());
        record.setArtifactObjectKey(objectKey);
        record.setArtifactFilename(spec.artifactFilename());
        record.setArtifactContentType(spec.contentType());
        record.setArtifactFileSize((long) content.length);
        record.setArtifactSha256(DocumentContextSupport.sha256Hex(content));
        record.setPageCount(Math.max(0, spec.pageCount()));
        record.setRetentionPolicy(policy.name());
        record.setArtifactExpireTime(computeExpireTime(policy, now));
        record.setArtifactCleaned(0);
        record.setParamsSnapshotJson(DocumentParamsSanitizer.sanitizeToJson(objectMapper, spec.rawParamsSummary()));
        record.setStatus("SUCCESS");
        record.setDurationMs(Math.max(0L, spec.durationMs()));
        record.setTraceId(resolveTraceId(spec.traceId()));
        record.setCreateTime(now);

        try {
            TenantContextHolder.runWithTenant(tenantId, () -> recordMapper.insert(record));
        } catch (RuntimeException ex) {
            try {
                storage.delete(objectKey);
            } catch (Exception ignored) {
                // 回滚补偿清理失败交由前缀兜底任务回收
            }
            throw ex;
        }
        return record;
    }

    /**
     * 分页查询文档处理与治理台账（无 {@code record:list-all} 权限时后端强制锁定仅查本人记录）。
     *
     * @param query    分页与筛选参数
     * @param operator 当前操作人上下文
     * @return 标准分页结果
     */
    public PageResult<DocRecordPageItemVO> pageRecords(DocRecordPageQuery query, DocumentOperatorContext operator) {
        DocRecordPageQuery safeQuery = query != null ? query : new DocRecordPageQuery();
        long current = Math.max(1L, safeQuery.getCurrent());
        long size = Math.min(100L, Math.max(1L, safeQuery.getSize()));
        Long workTenantId = operator.workTenantId();
        boolean canListAll = hasPermission(operator, PERM_LIST_ALL);
        boolean canDownloadAny = hasPermission(operator, PERM_DOWNLOAD_ANY);

        LambdaQueryWrapper<ExtDocRecord> wrapper = Wrappers.lambdaQuery();
        wrapper.eq(ExtDocRecord::getTenantId, workTenantId);
        if (!canListAll) {
            wrapper.eq(ExtDocRecord::getOperatorUserId, operator.userId());
        }
        DocumentContextSupport.applyContainsLike(wrapper, ExtDocRecord::getRecordNo, safeQuery.getRecordNo());
        String opType = DocumentContextSupport.trimToNull(safeQuery.getOperationType());
        if (opType != null) {
            wrapper.eq(ExtDocRecord::getOperationType, opType.toUpperCase());
        }
        String status = DocumentContextSupport.trimToNull(safeQuery.getStatus());
        if (status != null) {
            wrapper.eq(ExtDocRecord::getStatus, status.toUpperCase());
        }
        String retention = DocumentContextSupport.trimToNull(safeQuery.getRetentionPolicy());
        if (retention != null) {
            wrapper.eq(ExtDocRecord::getRetentionPolicy, retention.toUpperCase());
        }
        if (safeQuery.getArtifactCleaned() != null) {
            wrapper.eq(ExtDocRecord::getArtifactCleaned, safeQuery.getArtifactCleaned());
        }
        if (safeQuery.getBeginTime() != null) {
            wrapper.ge(ExtDocRecord::getCreateTime, safeQuery.getBeginTime());
        }
        if (safeQuery.getEndTime() != null) {
            wrapper.le(ExtDocRecord::getCreateTime, safeQuery.getEndTime());
        }
        String keyword = DocumentContextSupport.trimToNull(safeQuery.getKeyword());
        if (keyword != null) {
            wrapper.and(w -> {
                DocumentContextSupport.applyContainsLike(w, ExtDocRecord::getTemplateCode, keyword);
                w.or();
                DocumentContextSupport.applyContainsLike(w, ExtDocRecord::getTemplateName, keyword);
                w.or();
                DocumentContextSupport.applyContainsLike(w, ExtDocRecord::getSourceFilename, keyword);
                w.or();
                DocumentContextSupport.applyContainsLike(w, ExtDocRecord::getArtifactFilename, keyword);
            });
        }
        wrapper.orderByDesc(ExtDocRecord::getCreateTime).orderByDesc(ExtDocRecord::getId);

        Page<ExtDocRecord> page = TenantContextHolder.runWithTenant(
                workTenantId,
                () -> recordMapper.selectPage(new Page<>(current, size), wrapper)
        );
        if (CollectionUtils.isEmpty(page.getRecords())) {
            return PageResult.empty(current, size);
        }
        return DocumentContextSupport.toPageResult(
                page, entity -> toPageItemVO(entity, operator.userId(), canDownloadAny)
        );
    }

    /**
     * 查询单条文档归档台账详情（非本人须持有 {@code record:list-all} 权限）。
     *
     * @param id       台账主键
     * @param operator 当前操作人上下文
     * @return 台账详情视图
     */
    public DocRecordDetailVO getRecordDetail(Long id, DocumentOperatorContext operator) {
        ExtDocRecord entity = requireRecordInTenant(operator.workTenantId(), id);
        boolean isOwner = Objects.equals(entity.getOperatorUserId(), operator.userId());
        boolean canListAll = hasPermission(operator, PERM_LIST_ALL);
        boolean canDownloadAny = hasPermission(operator, PERM_DOWNLOAD_ANY);
        if (!isOwner && !canListAll && !canDownloadAny) {
            throw new BusinessException(ExtDocumentResultCode.DOC_RECORD_NOT_FOUND);
        }
        return toDetailVO(entity, isOwner, canDownloadAny);
    }

    /**
     * 读取零凭据同源预览二进制流（跨人访问强校 {@code record:download-any}，已清理返回 {@code 124021}）。
     *
     * @param id       台账主键
     * @param operator 当前操作人上下文
     * @return 产物二进制载体
     */
    public RecordBinaryContent loadRecordPreview(Long id, DocumentOperatorContext operator) {
        ExtDocRecord entity = requireAccessibleArtifactRecord(id, operator);
        byte[] bytes = downloadObjectBytes(entity.getArtifactObjectKey());
        boolean crossUser = !Objects.equals(entity.getOperatorUserId(), operator.userId());
        return new RecordBinaryContent(
                entity.getArtifactContentType(),
                entity.getArtifactFilename(),
                bytes,
                crossUser
        );
    }

    /**
     * 渲染既有 PDF 归档记录的指定页（1-based）PNG 定位底图（{@code DPI <= 150}）。
     *
     * @param id             台账主键
     * @param pageNo         目标页码（1-based）
     * @param requestedDpi   请求 DPI（空或超上限自动夹紧）
     * @param sourcePassword 可选源 PDF 口令
     * @param operator       当前操作人上下文
     * @return PNG 图像字节数组
     */
    public byte[] renderRecordPageImage(
            Long id,
            int pageNo,
            Float requestedDpi,
            String sourcePassword,
            DocumentOperatorContext operator
    ) {
        ExtDocRecord entity = requireAccessibleArtifactRecord(id, operator);
        if (!PDF_MIME.equalsIgnoreCase(entity.getArtifactContentType())) {
            throw new BusinessException(ExtDocumentResultCode.DOC_PDF_FILE_INVALID, "该记录产物不是 PDF 文件，不支持页图预览");
        }
        byte[] pdfBytes = downloadObjectBytes(entity.getArtifactObjectKey());
        return governanceEngine.renderPagePng(pdfBytes, pageNo, requestedDpi, sourcePassword);
    }

    /**
     * 现签 5 分钟短 TTL {@code attachment} 预签名下载链接（跨人下载强校 {@code record:download-any}）。
     *
     * @param id       台账主键
     * @param operator 当前操作人上下文
     * @return 短链下载视图
     */
    public DocRecordDownloadUrlVO issueDownloadUrl(Long id, DocumentOperatorContext operator) {
        ExtDocRecord entity = requireAccessibleArtifactRecord(id, operator);
        StorageOperations storage = requireStorageOperations();
        int expireSeconds = properties.getDownloadUrlExpireSeconds() > 0
                ? properties.getDownloadUrlExpireSeconds()
                : 300;
        Duration duration = Duration.ofSeconds(expireSeconds);
        String filename = StringUtils.hasText(entity.getArtifactFilename())
                ? entity.getArtifactFilename()
                : entity.getRecordNo();
        String safeDisposition = "attachment; filename=\"" + filename.replace("\"", "_") + "\"";
        try {
            PresignedUrl presigned = storage.getPresignedUrl(
                    PresignedDownloadRequest.builder()
                            .path(entity.getArtifactObjectKey())
                            .duration(duration)
                            .downloadFilename(filename)
                            .responseContentType(entity.getArtifactContentType())
                            .responseContentDisposition(safeDisposition)
                            .build()
            );
            Instant expireAt = presigned != null && presigned.getExpiration() != null
                    ? presigned.getExpiration()
                    : Instant.now(clock).plus(duration);
            String url = presigned != null ? presigned.getUrl() : null;
            if (!StringUtils.hasText(url)) {
                url = "/admin/ext/document/records/" + entity.getId() + "/preview?download=true";
            }
            return DocRecordDownloadUrlVO.builder()
                    .recordId(entity.getId())
                    .filename(filename)
                    .downloadUrl(url)
                    .expireAt(expireAt)
                    .build();
        } catch (UnsupportedOperationException | StorageException ex) {
            // 本地存储驱动未启用签名直链时平滑回退同源受权下载端点
            return DocRecordDownloadUrlVO.builder()
                    .recordId(entity.getId())
                    .filename(filename)
                    .downloadUrl("/admin/ext/document/records/" + entity.getId() + "/preview?download=true")
                    .expireAt(Instant.now(clock).plus(duration))
                    .build();
        }
    }

    /**
     * 读取既有未清理 PDF 记录用于二次治理（绝不修改原记录）。
     *
     * @param sourceRecordId 来源记录主键
     * @param operator       当前操作人上下文
     * @return 源 PDF 字节与元信息
     */
    public SecondaryGovernanceSource loadPdfRecordForSecondaryGovernance(
            Long sourceRecordId,
            DocumentOperatorContext operator
    ) {
        ExtDocRecord entity = requireAccessibleArtifactRecord(sourceRecordId, operator);
        if (!PDF_MIME.equalsIgnoreCase(entity.getArtifactContentType())) {
            throw new BusinessException(ExtDocumentResultCode.DOC_PDF_FILE_INVALID, "来源记录产物不是 PDF 格式，无法二次治理");
        }
        byte[] pdfBytes = downloadObjectBytes(entity.getArtifactObjectKey());
        return new SecondaryGovernanceSource(
                entity.getId(),
                entity.getArtifactFilename(),
                entity.getArtifactSha256(),
                pdfBytes
        );
    }

    /**
     * 构造前端统一操作结果摘要视图。
     *
     * @param record 台账实体
     * @return 结果视图
     */
    public static DocOperationResultVO toOperationResultVO(ExtDocRecord record) {
        return DocOperationResultVO.builder()
                .recordId(record.getId())
                .recordNo(record.getRecordNo())
                .operationType(record.getOperationType())
                .filename(record.getArtifactFilename())
                .contentType(record.getArtifactContentType())
                .fileSize(record.getArtifactFileSize() != null ? record.getArtifactFileSize() : 0L)
                .sha256(record.getArtifactSha256())
                .pageCount(record.getPageCount() != null ? record.getPageCount() : 0)
                .retentionPolicy(record.getRetentionPolicy())
                .artifactExpireTime(record.getArtifactExpireTime())
                .previewUrl("/admin/ext/document/records/" + record.getId() + "/preview")
                .build();
    }

    private ExtDocRecord requireAccessibleArtifactRecord(Long id, DocumentOperatorContext operator) {
        ExtDocRecord entity = requireRecordInTenant(operator.workTenantId(), id);
        boolean isOwner = Objects.equals(entity.getOperatorUserId(), operator.userId());
        if (!isOwner && !hasPermission(operator, PERM_DOWNLOAD_ANY)) {
            throw new BusinessException(ExtDocumentResultCode.DOC_RECORD_NOT_FOUND);
        }
        if (Objects.equals(entity.getArtifactCleaned(), 1) || !StringUtils.hasText(entity.getArtifactObjectKey())) {
            throw new BusinessException(ExtDocumentResultCode.DOC_RECORD_ARTIFACT_CLEANED);
        }
        return entity;
    }

    private ExtDocRecord requireRecordInTenant(Long workTenantId, Long id) {
        if (id == null || id <= 0L) {
            throw new BusinessException(ExtDocumentResultCode.DOC_RECORD_NOT_FOUND);
        }
        ExtDocRecord entity = TenantContextHolder.runWithTenant(workTenantId, () -> recordMapper.selectOne(
                Wrappers.<ExtDocRecord>lambdaQuery()
                        .eq(ExtDocRecord::getTenantId, workTenantId)
                        .eq(ExtDocRecord::getId, id)
        ));
        if (entity == null) {
            throw new BusinessException(ExtDocumentResultCode.DOC_RECORD_NOT_FOUND);
        }
        return entity;
    }

    private byte[] downloadObjectBytes(String objectKey) {
        StorageOperations storage = requireStorageOperations();
        try (InputStream in = storage.download(objectKey)) {
            byte[] bytes = in.readAllBytes();
            if (bytes.length == 0) {
                throw new BusinessException(ExtDocumentResultCode.DOC_RECORD_ARTIFACT_CLEANED, "文档产物内容为空或已被删除");
            }
            return bytes;
        } catch (StorageException | IOException ex) {
            throw new BusinessException(ExtDocumentResultCode.DOC_RECORD_ARTIFACT_CLEANED, "读取文档产物失败", ex);
        }
    }

    private boolean hasPermission(DocumentOperatorContext operator, String permission) {
        RemotePermissionService permissionService = remotePermissionServiceProvider != null
                ? remotePermissionServiceProvider.getIfAvailable()
                : null;
        if (permissionService == null) {
            return operator.superAdmin();
        }
        ActorExecutionCheckDTO check = permissionService.checkActorExecution(
                operator.ownerTenantId(),
                operator.workTenantId(),
                operator.userId(),
                permission
        );
        return check != null && check.userActive() && check.permitted();
    }

    private LocalDateTime computeExpireTime(DocumentRetentionPolicy policy, LocalDateTime now) {
        return switch (policy) {
            case TRIAL_TEMP -> now.plusHours(Math.max(1, properties.getTrialRetentionHours()));
            case STANDARD -> now.plusDays(Math.max(1, properties.getStandardRetentionDays()));
            case PERMANENT -> null;
        };
    }

    private static String generateRecordNo(LocalDateTime now) {
        String suffix = UUID.randomUUID().toString().replace("-", "").substring(0, 8).toUpperCase();
        return "DOC" + RECORD_NO_TIME_FMT.format(now) + suffix;
    }

    private static String resolveTraceId(String explicitTraceId) {
        if (StringUtils.hasText(explicitTraceId)) {
            return explicitTraceId.trim();
        }
        String mdcTrace = MDC.get("traceId");
        return StringUtils.hasText(mdcTrace) ? mdcTrace.trim() : null;
    }

    private StorageOperations requireStorageOperations() {
        StorageOperations storage = storageOperationsProvider != null ? storageOperationsProvider.getIfAvailable() : null;
        if (storage == null) {
            throw new BusinessException(CommonResultCode.SERVICE_UNAVAILABLE, "对象存储服务未启用");
        }
        return storage;
    }

    private static DocRecordPageItemVO toPageItemVO(ExtDocRecord entity, Long currentUserId, boolean canDownloadAny) {
        boolean isOwner = Objects.equals(entity.getOperatorUserId(), currentUserId);
        boolean cleaned = Objects.equals(entity.getArtifactCleaned(), 1);
        boolean hasAccess = !cleaned && (isOwner || canDownloadAny);
        boolean isPdf = PDF_MIME.equalsIgnoreCase(entity.getArtifactContentType());
        return DocRecordPageItemVO.builder()
                .id(entity.getId())
                .recordNo(entity.getRecordNo())
                .bizType(entity.getBizType())
                .bizNo(entity.getBizNo())
                .operationType(entity.getOperationType())
                .templateId(entity.getTemplateId())
                .templateCode(entity.getTemplateCode())
                .templateName(entity.getTemplateName())
                .templateRevision(entity.getTemplateRevision())
                .sourceRecordId(entity.getSourceRecordId())
                .operatorUserId(entity.getOperatorUserId())
                .operatorUsername(entity.getOperatorUsername())
                .sourceFilename(entity.getSourceFilename())
                .sourceSha256(entity.getSourceSha256())
                .sourceFileSize(entity.getSourceFileSize())
                .artifactFilename(entity.getArtifactFilename())
                .artifactContentType(entity.getArtifactContentType())
                .artifactFileSize(entity.getArtifactFileSize())
                .artifactSha256(entity.getArtifactSha256())
                .pageCount(entity.getPageCount())
                .retentionPolicy(entity.getRetentionPolicy())
                .artifactExpireTime(entity.getArtifactExpireTime())
                .artifactCleaned(cleaned)
                .status(entity.getStatus())
                .errorMessage(entity.getErrorMessage())
                .durationMs(entity.getDurationMs())
                .traceId(entity.getTraceId())
                .createTime(entity.getCreateTime())
                .canPreview(hasAccess)
                .canDownload(hasAccess)
                .canRegovern(hasAccess && isPdf)
                .build();
    }

    private static DocRecordDetailVO toDetailVO(ExtDocRecord entity, boolean isOwner, boolean canDownloadAny) {
        boolean cleaned = Objects.equals(entity.getArtifactCleaned(), 1);
        boolean hasAccess = !cleaned && (isOwner || canDownloadAny);
        boolean isPdf = PDF_MIME.equalsIgnoreCase(entity.getArtifactContentType());
        return DocRecordDetailVO.builder()
                .id(entity.getId())
                .recordNo(entity.getRecordNo())
                .bizType(entity.getBizType())
                .bizNo(entity.getBizNo())
                .operationType(entity.getOperationType())
                .templateId(entity.getTemplateId())
                .templateCode(entity.getTemplateCode())
                .templateName(entity.getTemplateName())
                .templateRevision(entity.getTemplateRevision())
                .sourceRecordId(entity.getSourceRecordId())
                .operatorUserId(entity.getOperatorUserId())
                .operatorUsername(entity.getOperatorUsername())
                .sourceFilename(entity.getSourceFilename())
                .sourceSha256(entity.getSourceSha256())
                .sourceFileSize(entity.getSourceFileSize())
                .artifactFilename(entity.getArtifactFilename())
                .artifactContentType(entity.getArtifactContentType())
                .artifactFileSize(entity.getArtifactFileSize())
                .artifactSha256(entity.getArtifactSha256())
                .pageCount(entity.getPageCount())
                .retentionPolicy(entity.getRetentionPolicy())
                .artifactExpireTime(entity.getArtifactExpireTime())
                .artifactCleaned(cleaned)
                .paramsSnapshotJson(entity.getParamsSnapshotJson())
                .status(entity.getStatus())
                .errorMessage(entity.getErrorMessage())
                .durationMs(entity.getDurationMs())
                .traceId(entity.getTraceId())
                .createTime(entity.getCreateTime())
                .canPreview(hasAccess)
                .canDownload(hasAccess)
                .canRegovern(hasAccess && isPdf)
                .previewUrl(hasAccess ? "/admin/ext/document/records/" + entity.getId() + "/preview" : null)
                .build();
    }

    /**
     * 产物落盘与台账创建参数包。
     */
    public record ArtifactPersistSpec(
            Long tenantId,
            Long operatorUserId,
            String operatorUsername,
            DocumentOperationType operationType,
            Long templateId,
            String templateCode,
            String templateName,
            Integer templateRevision,
            Long sourceRecordId,
            String sourceFilename,
            String sourceSha256,
            Long sourceFileSize,
            String artifactFilename,
            String fileExtension,
            String contentType,
            byte[] content,
            int pageCount,
            DocumentRetentionPolicy retentionPolicy,
            Map<String, Object> rawParamsSummary,
            long durationMs,
            String traceId,
            String bizType,
            String bizNo
    ) {
        public ArtifactPersistSpec {
            rawParamsSummary = rawParamsSummary != null ? rawParamsSummary : Collections.emptyMap();
        }
    }

    /**
     * 预览或下载二进制载体。
     *
     * @param contentType MIME 类型
     * @param filename    展示文件名
     * @param bytes       字节数组
     * @param crossUser   是否跨用户读取
     */
    public record RecordBinaryContent(String contentType, String filename, byte[] bytes, boolean crossUser) {
    }

    /**
     * 二次治理来源 PDF 记录载体。
     *
     * @param recordId       原记录主键
     * @param sourceFilename 原文件名
     * @param sourceSha256   原产物 SHA-256
     * @param pdfBytes       原 PDF 字节数组
     */
    public record SecondaryGovernanceSource(Long recordId, String sourceFilename, String sourceSha256, byte[] pdfBytes) {
    }
}
