package io.github.atengk.solid.ext.document.service;

import io.github.atengk.boot.core.code.CommonResultCode;
import io.github.atengk.boot.core.exception.BusinessException;
import io.github.atengk.boot.storage.exception.StorageException;
import io.github.atengk.boot.storage.model.PresignedUploadRequest;
import io.github.atengk.boot.storage.model.PresignedUrl;
import io.github.atengk.boot.storage.model.StorageUploadRequest;
import io.github.atengk.boot.storage.properties.StorageProperties;
import io.github.atengk.boot.storage.template.StorageOperations;
import io.github.atengk.solid.ext.document.enums.DocumentUploadMode;
import io.github.atengk.solid.ext.document.enums.ExtDocumentResultCode;
import io.github.atengk.solid.ext.document.properties.SolidExtDocumentProperties;
import io.github.atengk.solid.ext.document.request.DocGovernUploadInitRequest;
import io.github.atengk.solid.ext.document.session.DocUploadSession;
import io.github.atengk.solid.ext.document.session.DocUploadSessionStatus;
import io.github.atengk.solid.ext.document.session.DocUploadSessionStore;
import io.github.atengk.solid.ext.document.support.DocumentContextSupport;
import io.github.atengk.solid.ext.document.support.DocumentObjectKeySupport;
import io.github.atengk.solid.ext.document.support.DocumentOperatorContext;
import io.github.atengk.solid.ext.document.support.DocumentSecurityGuard;
import io.github.atengk.solid.ext.document.vo.DocGovernUploadInitVO;
import io.github.atengk.solid.ext.document.vo.DocGovernUploadPartUrlVO;
import io.github.atengk.solid.ext.document.vo.DocGovernUploadPartVO;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.util.StringUtils;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;

/**
 * 大 PDF（{@code <= 20MB}）三模自适应上传、幂等页图收敛与治理提交一步原子消费服务。
 *
 * @author Ateng
 * @since 2026-12-17
 */
@Slf4j
@RequiredArgsConstructor
public class DocGovernUploadService {

    /**
     * S3 单文件预签名直传与分片直传的默认切换阈值（5MB）
     */
    public static final long PRESIGNED_SINGLE_THRESHOLD_BYTES = 5L * 1024 * 1024;

    /**
     * 服务端原始二进制流分片代理单片上限（4MB，避开全局 5MB Multipart 限制）
     */
    public static final long PROXY_PART_SIZE_BYTES = 4L * 1024 * 1024;

    public static final String MODE_PRESIGNED_SINGLE = "PRESIGNED_SINGLE";
    public static final String MODE_PRESIGNED_MULTIPART = "PRESIGNED_MULTIPART";
    public static final String MODE_SERVER_PROXY = "SERVER_PROXY";

    private static final ZoneId SHANGHAI_ZONE = ZoneId.of("Asia/Shanghai");

    private final SolidExtDocumentProperties properties;
    private final DocumentSecurityGuard securityGuard;
    private final DocUploadSessionStore sessionStore;
    private final ObjectProvider<StorageOperations> storageOperationsProvider;
    private final ObjectProvider<StorageProperties> storagePropertiesProvider;

    /**
     * 初始化待治理大 PDF 上传会话并裁决三模传输协议。
     *
     * @param operator 当前操作人上下文
     * @param request  初始化参数
     * @return 上传令牌与调度参数
     */
    public DocGovernUploadInitVO initUpload(DocumentOperatorContext operator, DocGovernUploadInitRequest request) {
        String safeFilename = DocumentContextSupport.sanitizeFilename(request.getFilename());
        if (!safeFilename.toLowerCase(Locale.ROOT).endsWith(".pdf")) {
            throw new BusinessException(ExtDocumentResultCode.DOC_PDF_FILE_INVALID, "仅允许上传 .pdf 格式文件");
        }
        long declaredSize = request.getFileSize() != null ? request.getFileSize() : 0L;
        long maxBytes = properties.getMaxPdfInputBytes();
        if (declaredSize < 1L || declaredSize > maxBytes) {
            throw new BusinessException(
                    ExtDocumentResultCode.DOC_PDF_FILE_INVALID,
                    "待治理 PDF 文件大小必须介于 1 ~ " + maxBytes + " 字节"
            );
        }

        StorageOperations storage = requireStorageOperations();
        String storageType = resolveStorageType();
        String mode = resolveEffectiveUploadMode(properties.getUploadMode(), storageType, declaredSize);
        String uploadToken = UUID.randomUUID().toString().replace("-", "");
        String objectKey = DocumentObjectKeySupport.tmpInputKey(operator.workTenantId(), LocalDate.now(SHANGHAI_ZONE));
        Duration sessionTtl = properties.getTmpInputOrphanTtl() != null
                ? properties.getTmpInputOrphanTtl()
                : Duration.ofHours(24);

        long partSize;
        int totalParts;
        String multipartUploadId = null;
        String uploadUrl = null;
        Map<String, String> uploadHeaders = Collections.emptyMap();
        List<DocGovernUploadPartUrlVO> partUrls = Collections.emptyList();

        if (MODE_PRESIGNED_SINGLE.equals(mode)) {
            partSize = declaredSize;
            totalParts = 1;
            try {
                PresignedUrl presigned = storage.getPresignedUploadUrl(
                        PresignedUploadRequest.builder()
                                .path(objectKey)
                                .duration(Duration.ofHours(1))
                                .contentType("application/pdf")
                                .contentLength(declaredSize)
                                .build()
                );
                uploadUrl = presigned.getUrl();
                uploadHeaders = presigned.getHeaders() != null ? presigned.getHeaders() : Collections.emptyMap();
            } catch (StorageException ex) {
                throw new BusinessException(ExtDocumentResultCode.DOC_UPLOAD_SESSION_INVALID, "签发直传地址失败", ex);
            }
        } else if (MODE_PRESIGNED_MULTIPART.equals(mode)) {
            partSize = PRESIGNED_SINGLE_THRESHOLD_BYTES;
            totalParts = calculateTotalParts(declaredSize, partSize);
            try {
                multipartUploadId = storage.initiateChunkedUpload(objectKey);
                List<DocGovernUploadPartUrlVO> urls = new ArrayList<>(totalParts);
                for (int i = 1; i <= totalParts; i++) {
                    PresignedUrl partUrl = storage.getPresignedUploadPartUrl(
                            objectKey, multipartUploadId, i, Duration.ofHours(1)
                    );
                    urls.add(DocGovernUploadPartUrlVO.builder()
                            .partNumber(i)
                            .uploadUrl(partUrl.getUrl())
                            .build());
                }
                partUrls = urls;
            } catch (RuntimeException ex) {
                abortChunkedQuietly(storage, multipartUploadId);
                throw new BusinessException(ExtDocumentResultCode.DOC_UPLOAD_SESSION_INVALID, "初始化分片直传失败", ex);
            }
        } else {
            partSize = PROXY_PART_SIZE_BYTES;
            totalParts = calculateTotalParts(declaredSize, partSize);
            if (totalParts > 1) {
                try {
                    multipartUploadId = storage.initiateChunkedUpload(objectKey);
                } catch (StorageException ex) {
                    throw new BusinessException(ExtDocumentResultCode.DOC_UPLOAD_SESSION_INVALID, "初始化代理分片会话失败", ex);
                }
            }
        }

        DocUploadSession session = DocUploadSession.builder()
                .uploadToken(uploadToken)
                .tenantId(operator.workTenantId())
                .operatorUserId(operator.userId())
                .originalFilename(safeFilename)
                .objectKey(objectKey)
                .storageType(storageType)
                .uploadMode(mode)
                .declaredSize(declaredSize)
                .partSize(partSize)
                .totalParts(totalParts)
                .multipartUploadId(multipartUploadId)
                .build();
        try {
            sessionStore.create(session, sessionTtl);
        } catch (RuntimeException ex) {
            abortChunkedQuietly(storage, multipartUploadId);
            throw ex;
        }

        LocalDateTime expireAt = LocalDateTime.ofInstant(
                Instant.ofEpochMilli(session.getExpireAtEpochMs()),
                SHANGHAI_ZONE
        );
        return DocGovernUploadInitVO.builder()
                .uploadToken(uploadToken)
                .uploadMode(mode)
                .partSize(partSize)
                .totalParts(totalParts)
                .uploadUrl(uploadUrl)
                .uploadHeaders(uploadHeaders)
                .partUrls(partUrls)
                .expireAt(expireAt)
                .build();
    }

    /**
     * 接收 {@code SERVER_PROXY} 模式原始二进制流分片上传（单片强制 {@code <= 4MB}）。
     *
     * @param operator            当前操作人上下文
     * @param uploadToken         上传会话令牌
     * @param partNumber          1-based 分片序号
     * @param contentLengthHeader 申报字节长度（未知时传 -1）
     * @param bodyStream          HTTP 请求体原始二进制流
     * @return 分片回执
     */
    public DocGovernUploadPartVO uploadProxyPart(
            DocumentOperatorContext operator,
            String uploadToken,
            int partNumber,
            long contentLengthHeader,
            InputStream bodyStream
    ) {
        DocUploadSession session = sessionStore.get(uploadToken);
        if (session == null
                || !Objects.equals(session.getTenantId(), operator.workTenantId())
                || !Objects.equals(session.getOperatorUserId(), operator.userId())) {
            throw new BusinessException(ExtDocumentResultCode.DOC_UPLOAD_SESSION_INVALID);
        }
        if (session.getStatus() != DocUploadSessionStatus.INIT) {
            throw new BusinessException(ExtDocumentResultCode.DOC_UPLOAD_SESSION_INVALID, "上传会话已完成或已失效");
        }
        if (!MODE_SERVER_PROXY.equals(session.getUploadMode())) {
            throw new BusinessException(ExtDocumentResultCode.DOC_UPLOAD_SESSION_INVALID, "当前会话未使用服务端代理模式");
        }
        if (partNumber < 1 || partNumber > session.getTotalParts()) {
            throw new BusinessException(ExtDocumentResultCode.DOC_UPLOAD_SESSION_INVALID, "上传分片序号越界: " + partNumber);
        }

        long expectedSize = computeExpectedPartSize(session, partNumber);
        if (contentLengthHeader >= 0L && contentLengthHeader != expectedSize) {
            throw new BusinessException(ExtDocumentResultCode.DOC_UPLOAD_SESSION_INVALID, "分片字节数与初始化声明不一致");
        }
        byte[] chunkBytes = securityGuard.readBoundedBytes(
                bodyStream,
                PROXY_PART_SIZE_BYTES,
                ExtDocumentResultCode.DOC_PDF_FILE_INVALID
        );
        if (chunkBytes.length != expectedSize) {
            throw new BusinessException(ExtDocumentResultCode.DOC_UPLOAD_SESSION_INVALID, "实际接收分片长度与预期不符");
        }

        StorageOperations storage = requireStorageOperations();
        try {
            if (session.getTotalParts() == 1) {
                storage.upload(StorageUploadRequest.builder()
                        .path(session.getObjectKey())
                        .inputStream(new ByteArrayInputStream(chunkBytes))
                        .contentType("application/pdf")
                        .size(chunkBytes.length)
                        .publicRead(false)
                        .overwrite(true)
                        .build());
            } else {
                storage.uploadChunk(
                        session.getMultipartUploadId(),
                        partNumber,
                        new ByteArrayInputStream(chunkBytes),
                        chunkBytes.length
                );
            }
        } catch (StorageException ex) {
            throw new BusinessException(ExtDocumentResultCode.DOC_UPLOAD_SESSION_INVALID, "保存分片流至存储失败", ex);
        }

        sessionStore.markPartUploaded(uploadToken, partNumber, operator.workTenantId(), operator.userId());
        return DocGovernUploadPartVO.builder()
                .uploadToken(uploadToken)
                .partNumber(partNumber)
                .partSize(chunkBytes.length)
                .build();
    }

    /**
     * 在请求会话单页定位底图时执行幂等收敛（合并分片 + 真实字节/8KB 魔数/50 页防爆验证），保留会话供后续治理提交消费。
     *
     * @param operator       当前操作人上下文
     * @param uploadToken    上传会话令牌
     * @param sourcePassword 可选源 PDF 口令
     * @return 收敛后的 PDF 载荷与摘要
     */
    public ResolvedUploadPdf ensureReadyAndLoadPdf(
            DocumentOperatorContext operator,
            String uploadToken,
            String sourcePassword
    ) {
        DocUploadSession session = sessionStore.get(uploadToken);
        if (session == null
                || !Objects.equals(session.getTenantId(), operator.workTenantId())
                || !Objects.equals(session.getOperatorUserId(), operator.userId())) {
            throw new BusinessException(ExtDocumentResultCode.DOC_UPLOAD_SESSION_INVALID);
        }
        if (session.getStatus() == DocUploadSessionStatus.CONSUMING) {
            throw new BusinessException(ExtDocumentResultCode.DOC_UPLOAD_SESSION_INVALID, "上传会话已被消费");
        }

        StorageOperations storage = requireStorageOperations();
        boolean needsMerge = session.getStatus() == DocUploadSessionStatus.INIT;
        byte[] pdfBytes;
        try {
            if (needsMerge && StringUtils.hasText(session.getMultipartUploadId())) {
                assertAllPartsUploaded(session);
                storage.completeChunkedUpload(
                        session.getMultipartUploadId(), session.getObjectKey(), session.getTotalParts()
                );
            }
            pdfBytes = downloadBoundedPdf(storage, session.getObjectKey(), properties.getMaxPdfInputBytes());
            if (pdfBytes.length != session.getDeclaredSize()) {
                throw new BusinessException(
                        ExtDocumentResultCode.DOC_PDF_FILE_INVALID,
                        "真实落盘 PDF 大小与初始化声明不一致"
                );
            }
            int pageCount = securityGuard.validateGovernancePdfBytes(pdfBytes, sourcePassword);
            String sha256 = DocumentContextSupport.sha256Hex(pdfBytes);
            sessionStore.markReady(
                    uploadToken, operator.workTenantId(), operator.userId(), pdfBytes.length, sha256, pageCount
            );
            return new ResolvedUploadPdf(
                    session.getObjectKey(), session.getOriginalFilename(), pdfBytes, sha256, pageCount
            );
        } catch (RuntimeException ex) {
            if (needsMerge) {
                abortChunkedQuietly(storage, session.getMultipartUploadId());
            }
            if (!(ex instanceof BusinessException be
                    && Objects.equals(be.getCode(), ExtDocumentResultCode.DOC_PDF_PASSWORD_INCORRECT.getCode()))) {
                deleteTmpObjectQuietly(session.getObjectKey());
                sessionStore.delete(uploadToken);
            }
            throw ex;
        }
    }

    /**
     * 在治理或去密提交入口原子抢占并一步消费上传令牌（防并发重放），完成后由调用方 {@code finally} 删除临时源对象。
     *
     * @param operator       当前操作人上下文
     * @param uploadToken    上传会话令牌
     * @param sourcePassword 可选源 PDF 口令
     * @return 消费核验通过的源 PDF 载体
     */
    public ResolvedUploadPdf consumeForGovernance(
            DocumentOperatorContext operator,
            String uploadToken,
            String sourcePassword
    ) {
        DocUploadSession session = sessionStore.tryAcquireConsume(
                uploadToken, operator.workTenantId(), operator.userId()
        );
        StorageOperations storage = requireStorageOperations();
        try {
            boolean needsMerge = session.getVerifiedPageCount() <= 0
                    && StringUtils.hasText(session.getMultipartUploadId());
            if (needsMerge) {
                assertAllPartsUploaded(session);
                storage.completeChunkedUpload(
                        session.getMultipartUploadId(), session.getObjectKey(), session.getTotalParts()
                );
            }
            byte[] pdfBytes = downloadBoundedPdf(storage, session.getObjectKey(), properties.getMaxPdfInputBytes());
            if (pdfBytes.length != session.getDeclaredSize()) {
                throw new BusinessException(
                        ExtDocumentResultCode.DOC_PDF_FILE_INVALID,
                        "真实落盘 PDF 大小与初始化声明不一致"
                );
            }
            int pageCount = securityGuard.validateGovernancePdfBytes(pdfBytes, sourcePassword);
            String sha256 = DocumentContextSupport.sha256Hex(pdfBytes);
            sessionStore.delete(uploadToken);
            return new ResolvedUploadPdf(
                    session.getObjectKey(), session.getOriginalFilename(), pdfBytes, sha256, pageCount
            );
        } catch (RuntimeException ex) {
            abortChunkedQuietly(storage, session.getMultipartUploadId());
            deleteTmpObjectQuietly(session.getObjectKey());
            sessionStore.delete(uploadToken);
            throw ex;
        }
    }

    /**
     * 治理或去密消费完毕后即刻静默清理 {@code doc/tmp-input/} 临时源对象（兜底由 {@code B67} 24h 清扫）。
     *
     * @param objectKey 临时源对象键
     */
    public void deleteTmpObjectQuietly(String objectKey) {
        if (!StringUtils.hasText(objectKey)) {
            return;
        }
        StorageOperations storage = storageOperationsProvider != null ? storageOperationsProvider.getIfAvailable() : null;
        if (storage == null) {
            return;
        }
        try {
            storage.delete(objectKey);
        } catch (Exception ex) {
            log.warn("清理大 PDF 临时源对象失败，将由定时前缀清扫兜底: objectKey={}, error={}", objectKey, ex.getMessage());
        }
    }

    private static void assertAllPartsUploaded(DocUploadSession session) {
        if (!MODE_SERVER_PROXY.equals(session.getUploadMode())) {
            return;
        }
        int uploaded = session.getUploadedParts() != null ? session.getUploadedParts().size() : 0;
        if (uploaded < session.getTotalParts()) {
            throw new BusinessException(
                    ExtDocumentResultCode.DOC_UPLOAD_SESSION_INVALID,
                    "分片尚未全部上传完毕（已传 " + uploaded + "/" + session.getTotalParts() + "）"
            );
        }
    }

    private byte[] downloadBoundedPdf(StorageOperations storage, String objectKey, long maxBytes) {
        try (InputStream in = storage.download(objectKey)) {
            return securityGuard.readBoundedBytes(in, maxBytes, ExtDocumentResultCode.DOC_PDF_FILE_INVALID);
        } catch (StorageException ex) {
            throw new BusinessException(ExtDocumentResultCode.DOC_UPLOAD_SESSION_INVALID, "读取临时上传 PDF 失败", ex);
        } catch (IOException ex) {
            throw new BusinessException(ExtDocumentResultCode.DOC_UPLOAD_SESSION_INVALID, "关闭临时上传 PDF 流失败", ex);
        }
    }

    private String resolveStorageType() {
        StorageProperties props = storagePropertiesProvider != null ? storagePropertiesProvider.getIfAvailable() : null;
        if (props == null || !StringUtils.hasText(props.getType())) {
            return "local";
        }
        return props.getType().trim().toLowerCase(Locale.ROOT);
    }

    private static String resolveEffectiveUploadMode(DocumentUploadMode configured, String storageType, long fileSize) {
        if (configured == DocumentUploadMode.SERVER_PROXY || !"s3".equals(storageType)) {
            return MODE_SERVER_PROXY;
        }
        return fileSize <= PRESIGNED_SINGLE_THRESHOLD_BYTES ? MODE_PRESIGNED_SINGLE : MODE_PRESIGNED_MULTIPART;
    }

    private static int calculateTotalParts(long fileSize, long partSize) {
        return (int) Math.max(1L, (fileSize + partSize - 1L) / partSize);
    }

    private static long computeExpectedPartSize(DocUploadSession session, int partNumber) {
        long startOffset = (long) (partNumber - 1) * session.getPartSize();
        long remaining = session.getDeclaredSize() - startOffset;
        return Math.min(session.getPartSize(), remaining);
    }

    private StorageOperations requireStorageOperations() {
        StorageOperations storage = storageOperationsProvider != null ? storageOperationsProvider.getIfAvailable() : null;
        if (storage == null) {
            throw new BusinessException(CommonResultCode.SERVICE_UNAVAILABLE, "对象存储服务未启用");
        }
        return storage;
    }

    private static void abortChunkedQuietly(StorageOperations storage, String multipartUploadId) {
        if (storage == null || !StringUtils.hasText(multipartUploadId)) {
            return;
        }
        try {
            storage.abortChunkedUpload(multipartUploadId);
        } catch (Exception ex) {
            log.warn("中止未决分片上传失败: uploadId={}, error={}", multipartUploadId, ex.getMessage());
        }
    }

    /**
     * 已通过安全闸核验的大 PDF 临时源文件载体。
     *
     * @param objectKey 临时对象存储键
     * @param filename  净化后的原始文件名
     * @param pdfBytes  原始 PDF 字节数组
     * @param sha256    SHA-256 指纹
     * @param pageCount 文档总页数
     */
    public record ResolvedUploadPdf(
            String objectKey,
            String filename,
            byte[] pdfBytes,
            String sha256,
            int pageCount
    ) {
    }
}
