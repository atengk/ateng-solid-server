package io.github.atengk.solid.ext.ai.service;

import io.github.atengk.boot.core.code.CommonResultCode;
import io.github.atengk.boot.core.exception.BusinessException;
import io.github.atengk.boot.storage.exception.StorageException;
import io.github.atengk.boot.storage.model.PresignedUploadRequest;
import io.github.atengk.boot.storage.model.PresignedUrl;
import io.github.atengk.boot.storage.model.StorageUploadRequest;
import io.github.atengk.boot.storage.properties.StorageProperties;
import io.github.atengk.boot.storage.template.StorageOperations;
import io.github.atengk.solid.ext.ai.enums.AiKbFileFormat;
import io.github.atengk.solid.ext.ai.enums.AiUploadMode;
import io.github.atengk.solid.ext.ai.enums.ExtAiResultCode;
import io.github.atengk.solid.ext.ai.properties.SolidExtAiProperties;
import io.github.atengk.solid.ext.ai.request.AiKbDocUploadInitRequest;
import io.github.atengk.solid.ext.ai.session.AiUploadSession;
import io.github.atengk.solid.ext.ai.session.AiUploadSessionStatus;
import io.github.atengk.solid.ext.ai.session.AiUploadSessionStore;
import io.github.atengk.solid.ext.ai.support.AiKbDocSecurityGuard;
import io.github.atengk.solid.ext.ai.support.AiKbObjectKeySupport;
import io.github.atengk.solid.ext.ai.support.AiOperatorContext;
import io.github.atengk.solid.ext.ai.vo.AiKbUploadInitVO;
import io.github.atengk.solid.ext.ai.vo.AiKbUploadPartUrlVO;
import io.github.atengk.solid.ext.ai.vo.AiKbUploadPartVO;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.util.StringUtils;

import java.io.ByteArrayInputStream;
import java.io.InputStream;
import java.time.Duration;
import java.time.Instant;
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
 * 知识库文档（{@code <= 20MB}）三模自适应上传、4MB 分片代理与一步原子消费服务。
 *
 * @author Ateng
 * @since 2026-12-17
 */
@Slf4j
@RequiredArgsConstructor
public class AiKbUploadService {

    public static final String MODE_PRESIGNED_SINGLE = "PRESIGNED_SINGLE";
    public static final String MODE_PRESIGNED_MULTIPART = "PRESIGNED_MULTIPART";
    public static final String MODE_SERVER_PROXY = "SERVER_PROXY";

    private static final long MAX_PROXY_PART_SIZE_BYTES = 4L * 1024 * 1024;
    private static final long S3_MULTIPART_MIN_PART_BYTES = 5L * 1024 * 1024;
    private static final ZoneId DEFAULT_ZONE = ZoneId.of("Asia/Shanghai");

    private final SolidExtAiProperties properties;
    private final AiKbDocSecurityGuard securityGuard;
    private final AiUploadSessionStore sessionStore;
    private final ObjectProvider<StorageOperations> storageOperationsProvider;
    private final ObjectProvider<StorageProperties> storagePropertiesProvider;

    /**
     * 初始化知识库文档上传会话并自动裁决三模传输协议。
     *
     * @param operator 当前操作人上下文
     * @param kbId     目标知识库主键
     * @param request  初始化参数
     * @return 上传令牌、分片及预签名参数
     */
    public AiKbUploadInitVO initUpload(AiOperatorContext operator, Long kbId, AiKbDocUploadInitRequest request) {
        long maxFileBytes = getMaxFileBytes();
        long declaredSize = request.getFileSize() != null ? request.getFileSize() : 0L;
        AiKbDocSecurityGuard.DeclaredKbUpload declared = securityGuard.validateDeclaredUpload(
                request.getFilename(), declaredSize, maxFileBytes
        );

        StorageOperations storage = requireStorageOperations();
        String storageType = resolveStorageType();
        String mode = resolveEffectiveUploadMode(getConfiguredUploadMode(), storageType, declaredSize);
        String uploadToken = UUID.randomUUID().toString().replace("-", "");
        String tmpObjectKey = AiKbObjectKeySupport.buildTmpObjectKey(operator.workTenantId(), declared.format());
        Duration sessionTtl = getSessionTtl();

        long partSize;
        int totalParts;
        String multipartUploadId = null;
        String uploadUrl = null;
        Map<String, String> uploadHeaders = Collections.emptyMap();
        List<AiKbUploadPartUrlVO> partUrls = Collections.emptyList();

        if (MODE_PRESIGNED_SINGLE.equals(mode)) {
            partSize = declaredSize;
            totalParts = 1;
            try {
                PresignedUrl presigned = storage.getPresignedUploadUrl(
                        PresignedUploadRequest.builder()
                                .path(tmpObjectKey)
                                .duration(Duration.ofHours(1))
                                .contentType(declared.format().getContentType())
                                .contentLength(declaredSize)
                                .build()
                );
                uploadUrl = presigned.getUrl();
                uploadHeaders = presigned.getHeaders() != null ? presigned.getHeaders() : Collections.emptyMap();
            } catch (StorageException ex) {
                throw new BusinessException(ExtAiResultCode.AI_KB_UPLOAD_SESSION_INVALID, "签发直传地址失败", ex);
            }
        } else if (MODE_PRESIGNED_MULTIPART.equals(mode)) {
            partSize = S3_MULTIPART_MIN_PART_BYTES;
            totalParts = calculateTotalParts(declaredSize, partSize);
            try {
                multipartUploadId = storage.initiateChunkedUpload(tmpObjectKey);
                List<AiKbUploadPartUrlVO> urls = new ArrayList<>(totalParts);
                for (int i = 1; i <= totalParts; i++) {
                    PresignedUrl partUrl = storage.getPresignedUploadPartUrl(
                            tmpObjectKey, multipartUploadId, i, Duration.ofHours(1)
                    );
                    urls.add(AiKbUploadPartUrlVO.builder()
                            .partNumber(i)
                            .uploadUrl(partUrl.getUrl())
                            .build());
                }
                partUrls = urls;
            } catch (RuntimeException ex) {
                abortChunkedQuietly(storage, multipartUploadId);
                throw new BusinessException(ExtAiResultCode.AI_KB_UPLOAD_SESSION_INVALID, "初始化分片直传会话失败", ex);
            }
        } else {
            partSize = resolveProxyPartSize();
            totalParts = calculateTotalParts(declaredSize, partSize);
            if (totalParts > 1) {
                try {
                    multipartUploadId = storage.initiateChunkedUpload(tmpObjectKey);
                } catch (StorageException ex) {
                    throw new BusinessException(ExtAiResultCode.AI_KB_UPLOAD_SESSION_INVALID, "初始化代理分片上传失败", ex);
                }
            }
        }

        AiUploadSession session = AiUploadSession.builder()
                .uploadToken(uploadToken)
                .tenantId(operator.workTenantId())
                .kbId(kbId)
                .operatorUserId(operator.userId())
                .originalFilename(declared.safeFilename())
                .formatCode(declared.format().getExtension())
                .tmpObjectKey(tmpObjectKey)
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
                DEFAULT_ZONE
        );
        return AiKbUploadInitVO.builder()
                .uploadToken(uploadToken)
                .uploadMode(mode)
                .formatCode(declared.format().getExtension())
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
     * @param contentLengthHeader HTTP 声明内容长度（未知为 -1）
     * @param bodyStream          请求体原始流
     * @return 分片上传回执
     */
    public AiKbUploadPartVO uploadProxyPart(
            AiOperatorContext operator,
            String uploadToken,
            int partNumber,
            long contentLengthHeader,
            InputStream bodyStream
    ) {
        AiUploadSession session = sessionStore.get(uploadToken);
        if (session == null
                || !Objects.equals(session.getTenantId(), operator.workTenantId())
                || !Objects.equals(session.getOperatorUserId(), operator.userId())) {
            throw new BusinessException(ExtAiResultCode.AI_KB_UPLOAD_SESSION_INVALID);
        }
        if (session.getStatus() != AiUploadSessionStatus.INIT) {
            throw new BusinessException(ExtAiResultCode.AI_KB_UPLOAD_SESSION_INVALID, "上传会话已完成消费或已失效");
        }
        if (!MODE_SERVER_PROXY.equals(session.getUploadMode())) {
            throw new BusinessException(ExtAiResultCode.AI_KB_UPLOAD_SESSION_INVALID, "当前会话未使用服务端代理上传模式");
        }
        if (partNumber < 1 || partNumber > session.getTotalParts()) {
            throw new BusinessException(ExtAiResultCode.AI_KB_UPLOAD_SESSION_INVALID, "分片序号越界: " + partNumber);
        }

        long expectedSize = computeExpectedPartSize(session, partNumber);
        if (contentLengthHeader >= 0L && contentLengthHeader != expectedSize) {
            throw new BusinessException(ExtAiResultCode.AI_KB_UPLOAD_SESSION_INVALID, "分片字节数与初始化声明不一致");
        }
        byte[] chunkBytes = securityGuard.readBoundedBytes(bodyStream, MAX_PROXY_PART_SIZE_BYTES);
        if (chunkBytes.length != expectedSize) {
            throw new BusinessException(ExtAiResultCode.AI_KB_UPLOAD_SESSION_INVALID, "实际接收分片长度与预期不符");
        }

        StorageOperations storage = requireStorageOperations();
        AiKbFileFormat format = AiKbFileFormat.fromExtension(session.getFormatCode());
        String contentType = format != null ? format.getContentType() : "application/octet-stream";
        try {
            if (session.getTotalParts() == 1) {
                storage.upload(StorageUploadRequest.builder()
                        .path(session.getTmpObjectKey())
                        .inputStream(new ByteArrayInputStream(chunkBytes))
                        .contentType(contentType)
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
            throw new BusinessException(ExtAiResultCode.AI_KB_UPLOAD_SESSION_INVALID, "暂存分片写入存储失败", ex);
        }

        sessionStore.markPartUploaded(uploadToken, partNumber, operator.workTenantId(), session.getKbId(), operator.userId());
        return AiKbUploadPartVO.builder()
                .uploadToken(uploadToken)
                .partNumber(partNumber)
                .partSize(chunkBytes.length)
                .build();
    }

    /**
     * 一步原子抢占上传令牌、合并分片并执行 20MB / 8KB 魔数 / Zip 炸弹校验与 SHA-256 摘要提取。
     *
     * @param operator    当前操作人上下文
     * @param kbId        目标知识库主键
     * @param uploadToken 上传会话令牌
     * @return 校验通过的源字节与摘要信息（调用方归档完毕须在 finally 清理 {@code tmpObjectKey}）
     */
    public ConsumedKbUpload consumeAndValidate(AiOperatorContext operator, Long kbId, String uploadToken) {
        AiUploadSession session = sessionStore.tryAcquireConsume(
                uploadToken, operator.workTenantId(), kbId, operator.userId()
        );
        StorageOperations storage = requireStorageOperations();
        try {
            if (session.getTotalParts() > 1 && StringUtils.hasText(session.getMultipartUploadId())) {
                assertAllPartsUploaded(session);
                storage.completeChunkedUpload(
                        session.getMultipartUploadId(), session.getTmpObjectKey(), session.getTotalParts()
                );
            }
            byte[] bytes = downloadBoundedTmpFile(storage, session.getTmpObjectKey(), getMaxFileBytes());
            if (bytes.length != session.getDeclaredSize()) {
                throw new BusinessException(
                        ExtAiResultCode.AI_KB_DOC_FORMAT_INVALID,
                        "真实落盘文件大小与初始化声明不一致"
                );
            }
            AiKbDocSecurityGuard.ValidatedKbFile validated = securityGuard.validateFileBytes(
                    bytes, session.getOriginalFilename(), getMaxFileBytes()
            );
            sessionStore.delete(uploadToken);
            return new ConsumedKbUpload(session.getTmpObjectKey(), bytes, validated);
        } catch (RuntimeException ex) {
            abortChunkedQuietly(storage, session.getMultipartUploadId());
            deleteObjectQuietly(session.getTmpObjectKey());
            sessionStore.delete(uploadToken);
            throw ex;
        }
    }

    /**
     * 将已校验通过的文件归档写入永久前缀 {@code ext-ai/kb/{tenantId}/{kbId}/{uuid}.{ext}}。
     *
     * @param formalObjectKey 正式对象键
     * @param fileBytes       校验后文件字节
     * @param contentType     规范化 MIME
     */
    public void uploadFormalArchive(String formalObjectKey, byte[] fileBytes, String contentType) {
        StorageOperations storage = requireStorageOperations();
        try {
            storage.upload(StorageUploadRequest.builder()
                    .path(formalObjectKey)
                    .inputStream(new ByteArrayInputStream(fileBytes))
                    .contentType(contentType)
                    .size(fileBytes.length)
                    .publicRead(false)
                    .overwrite(true)
                    .build());
        } catch (StorageException ex) {
            throw new IllegalStateException("写入知识库正式归档源文件失败: " + ex.getMessage(), ex);
        }
    }

    /**
     * 静默清理存储对象（异常降级仅告警，暂存前缀由 B67 24h 扫除兜底）。
     *
     * @param objectKey 存储对象键
     */
    public void deleteObjectQuietly(String objectKey) {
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
            log.warn("清理存储对象失败: objectKey={}, error={}", objectKey, ex.getMessage());
        }
    }

    private byte[] downloadBoundedTmpFile(StorageOperations storage, String objectKey, long maxBytes) {
        try (InputStream in = storage.download(objectKey)) {
            return securityGuard.readBoundedBytes(in, maxBytes);
        } catch (StorageException ex) {
            throw new BusinessException(ExtAiResultCode.AI_KB_UPLOAD_SESSION_INVALID, "读取暂存上传文件失败", ex);
        } catch (BusinessException ex) {
            throw ex;
        } catch (Exception ex) {
            throw new BusinessException(ExtAiResultCode.AI_KB_UPLOAD_SESSION_INVALID, "关闭暂存上传流失败", ex);
        }
    }

    private static void assertAllPartsUploaded(AiUploadSession session) {
        if (!MODE_SERVER_PROXY.equals(session.getUploadMode())) {
            return;
        }
        int uploaded = session.getUploadedParts() != null ? session.getUploadedParts().size() : 0;
        if (uploaded < session.getTotalParts()) {
            throw new BusinessException(
                    ExtAiResultCode.AI_KB_UPLOAD_SESSION_INVALID,
                    "分片尚未全部上传完成（已上传 " + uploaded + "/" + session.getTotalParts() + "）"
            );
        }
    }

    private long getMaxFileBytes() {
        return properties != null && properties.getUpload() != null && properties.getUpload().getMaxFileBytes() > 0L
                ? properties.getUpload().getMaxFileBytes()
                : 20_971_520L;
    }

    private long resolveProxyPartSize() {
        long configured = properties != null && properties.getUpload() != null
                ? properties.getUpload().getPartSize()
                : MAX_PROXY_PART_SIZE_BYTES;
        if (configured <= 0L || configured > MAX_PROXY_PART_SIZE_BYTES) {
            return MAX_PROXY_PART_SIZE_BYTES;
        }
        return configured;
    }

    private AiUploadMode getConfiguredUploadMode() {
        return properties != null && properties.getUpload() != null && properties.getUpload().getMode() != null
                ? properties.getUpload().getMode()
                : AiUploadMode.AUTO;
    }

    private Duration getSessionTtl() {
        return properties != null && properties.getUpload() != null && properties.getUpload().getSessionTtl() != null
                ? properties.getUpload().getSessionTtl()
                : Duration.ofHours(2);
    }

    private String resolveStorageType() {
        StorageProperties props = storagePropertiesProvider != null ? storagePropertiesProvider.getIfAvailable() : null;
        if (props == null || !StringUtils.hasText(props.getType())) {
            return "local";
        }
        return props.getType().trim().toLowerCase(Locale.ROOT);
    }

    private String resolveEffectiveUploadMode(AiUploadMode configured, String storageType, long fileSize) {
        if (configured == AiUploadMode.SERVER_PROXY || !"s3".equals(storageType)) {
            return MODE_SERVER_PROXY;
        }
        long singleThreshold = properties != null && properties.getUpload() != null
                && properties.getUpload().getPresignedSingleThreshold() > 0L
                ? properties.getUpload().getPresignedSingleThreshold()
                : 20_971_520L;
        return fileSize <= singleThreshold ? MODE_PRESIGNED_SINGLE : MODE_PRESIGNED_MULTIPART;
    }

    private static int calculateTotalParts(long fileSize, long partSize) {
        return (int) Math.max(1L, (fileSize + partSize - 1L) / partSize);
    }

    private static long computeExpectedPartSize(AiUploadSession session, int partNumber) {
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
     * 一步原子消费并校验通过的暂存文件载体。
     *
     * @param tmpObjectKey 暂存对象键（消费后由调用方删除）
     * @param fileBytes    源文件字节数组
     * @param validated    安全校验与摘要元信息
     */
    public record ConsumedKbUpload(
            String tmpObjectKey,
            byte[] fileBytes,
            AiKbDocSecurityGuard.ValidatedKbFile validated
    ) {
    }
}
