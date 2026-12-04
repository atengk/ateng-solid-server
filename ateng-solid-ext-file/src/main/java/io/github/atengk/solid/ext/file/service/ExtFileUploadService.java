package io.github.atengk.solid.ext.file.service;

import io.github.atengk.boot.core.context.TenantContextHolder;
import io.github.atengk.boot.core.exception.BusinessException;
import io.github.atengk.boot.storage.exception.StorageException;
import io.github.atengk.boot.storage.model.PresignedUploadRequest;
import io.github.atengk.boot.storage.model.PresignedUrl;
import io.github.atengk.boot.storage.model.StorageObject;
import io.github.atengk.boot.storage.model.StorageUploadRequest;
import io.github.atengk.boot.storage.properties.StorageProperties;
import io.github.atengk.boot.storage.template.StorageOperations;
import io.github.atengk.solid.common.properties.SolidTenantProperties;
import io.github.atengk.solid.ext.file.entity.ExtFile;
import io.github.atengk.solid.ext.file.enums.ExtFileResultCode;
import io.github.atengk.solid.ext.file.enums.FileCategoryEnum;
import io.github.atengk.solid.ext.file.mapper.ExtFileMapper;
import io.github.atengk.solid.ext.file.properties.SolidExtFileProperties;
import io.github.atengk.solid.ext.file.request.FileUploadAbortRequest;
import io.github.atengk.solid.ext.file.request.FileUploadConfirmRequest;
import io.github.atengk.solid.ext.file.request.FileUploadInitRequest;
import io.github.atengk.solid.ext.file.session.FileUploadSession;
import io.github.atengk.solid.ext.file.session.FileUploadSessionStatus;
import io.github.atengk.solid.ext.file.session.FileUploadSessionStore;
import io.github.atengk.solid.ext.file.support.ExactLengthInputStream;
import io.github.atengk.solid.ext.file.support.ExtFileAccessUrlSupport;
import io.github.atengk.solid.ext.file.support.ExtFileContextSupport;
import io.github.atengk.solid.ext.file.support.ExtFileSecurityGuard;
import io.github.atengk.solid.ext.file.support.ExtFileUploadSupport;
import io.github.atengk.solid.ext.file.vo.ExtFileVO;
import io.github.atengk.solid.ext.file.vo.FileUploadInitVO;
import io.github.atengk.solid.ext.file.vo.FileUploadPartUrlVO;
import io.github.atengk.solid.ext.file.vo.FileUploadPartVO;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.util.StringUtils;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.time.Instant;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;

/**
 * 附件三态自适应上传协议、代理有界流转发与四步 Fail-Closed 安全闸确认服务。
 *
 * @author Ateng
 * @since 2026-12-04
 */
@Slf4j
@RequiredArgsConstructor
public class ExtFileUploadService {

    private static final int READ_BUFFER_SIZE = 4096;

    private final ExtFileMapper extFileMapper;
    private final SolidExtFileProperties extFileProperties;
    private final ExtFileSecurityGuard securityGuard;
    private final FileUploadSessionStore sessionStore;
    private final ObjectProvider<SolidTenantProperties> tenantPropertiesProvider;
    private final ObjectProvider<StorageOperations> storageOperationsProvider;
    private final ObjectProvider<StorageProperties> storagePropertiesProvider;

    /**
     * 初始化上传会话：校验容量与扩展名安全策略、绑定工作租户并裁决单文件直传、分片直传或服务端代理。
     *
     * @param request 上传初始化请求
     * @return 上传初始化响应
     */
    public FileUploadInitVO initUpload(FileUploadInitRequest request) {
        Long fileSize = request != null ? request.getFileSize() : null;
        if (fileSize == null || fileSize < 1L || fileSize > extFileProperties.getMaxFileSize().toBytes()) {
            throw new BusinessException(
                    ExtFileResultCode.FILE_SIZE_INVALID,
                    "文件大小必须介于 1 字节与 " + extFileProperties.getMaxFileSize().toMegabytes() + "MB 之间"
            );
        }

        ExtFileSecurityGuard.ValidatedInitFile validated = securityGuard.validateInit(
                request.getOriginalName(),
                request.getContentType()
        );
        String accessLevel = ExtFileUploadSupport.normalizeAccessLevel(request.getAccessLevel());
        Long tenantId = requireTenantId();
        ExtFileUploadSupport.OperatorSnapshot operator = ExtFileUploadSupport.resolveCurrentOperator();
        StorageOperations storage = requireStorageOperations();
        String storageType = resolveStorageType();

        String effectiveMode = ExtFileUploadSupport.resolveEffectiveUploadMode(
                extFileProperties,
                storageType,
                fileSize
        );
        String objectKey = ExtFileUploadSupport.generateObjectKey(accessLevel, tenantId, validated.fileExt());
        String uploadToken = UUID.randomUUID().toString().replace("-", "");
        String fileCategory = FileCategoryEnum.fromExtension(validated.fileExt()).getCode();

        long partSizeBytes;
        int totalParts;
        String chunkUploadId = null;
        String singleUploadUrl = null;
        Map<String, String> singleHeaders = Collections.emptyMap();
        List<FileUploadPartUrlVO> partUrls = Collections.emptyList();

        if (ExtFileUploadSupport.MODE_PRESIGNED_SINGLE.equals(effectiveMode)) {
            partSizeBytes = fileSize;
            totalParts = 1;
            try {
                PresignedUrl presigned = storage.getPresignedUploadUrl(
                        PresignedUploadRequest.builder()
                                .path(objectKey)
                                .duration(extFileProperties.getPresignedUploadTtl())
                                .contentType(validated.contentType())
                                .contentLength(fileSize)
                                .build()
                );
                singleUploadUrl = presigned.getUrl();
                singleHeaders = ExtFileUploadSupport.sanitizePresignedHeaders(presigned.getHeaders());
            } catch (StorageException ex) {
                throw new BusinessException(ExtFileResultCode.FILE_STORAGE_UNAVAILABLE, ex.getMsg(), ex);
            }
        } else if (ExtFileUploadSupport.MODE_PRESIGNED_MULTIPART.equals(effectiveMode)) {
            partSizeBytes = extFileProperties.getPartSize().toBytes();
            totalParts = calculateTotalParts(fileSize, partSizeBytes);
            try {
                chunkUploadId = storage.initiateChunkedUpload(objectKey);
                partUrls = presignAllParts(storage, objectKey, chunkUploadId, totalParts);
            } catch (RuntimeException ex) {
                abortChunkedQuietly(storage, chunkUploadId);
                if (ex instanceof StorageException storageEx) {
                    throw new BusinessException(ExtFileResultCode.FILE_STORAGE_UNAVAILABLE, storageEx.getMsg(), storageEx);
                }
                throw ex;
            }
        } else {
            partSizeBytes = extFileProperties.resolveEffectiveProxyPartSizeBytes();
            totalParts = calculateTotalParts(fileSize, partSizeBytes);
            if (totalParts > 1) {
                try {
                    chunkUploadId = storage.initiateChunkedUpload(objectKey);
                } catch (StorageException ex) {
                    throw new BusinessException(ExtFileResultCode.FILE_STORAGE_UNAVAILABLE, ex.getMsg(), ex);
                }
            }
        }

        FileUploadSession session = FileUploadSession.builder()
                .uploadToken(uploadToken)
                .tenantId(tenantId)
                .userId(operator.userId())
                .userName(operator.userName())
                .originalName(validated.originalName())
                .objectKey(objectKey)
                .storageType(storageType)
                .fileExt(validated.fileExt())
                .fileCategory(fileCategory)
                .contentType(validated.contentType())
                .fileSize(fileSize)
                .accessLevel(accessLevel)
                .uploadMode(effectiveMode)
                .partSize(partSizeBytes)
                .totalParts(totalParts)
                .chunkUploadId(chunkUploadId)
                .bizType(ExtFileContextSupport.trimToNull(request.getBizType()))
                .bizId(ExtFileContextSupport.trimToNull(request.getBizId()))
                .remark(ExtFileContextSupport.trimToNull(request.getRemark()))
                .build();

        try {
            sessionStore.create(session, extFileProperties.getSessionTtl());
        } catch (RuntimeException ex) {
            abortChunkedQuietly(storage, chunkUploadId);
            throw ex;
        }

        LocalDateTime expireAt = LocalDateTime.ofInstant(
                Instant.ofEpochMilli(session.getExpireAtEpochMs()),
                ExtFileAccessUrlSupport.SHANGHAI_ZONE
        );
        return FileUploadInitVO.builder()
                .uploadToken(uploadToken)
                .uploadMode(effectiveMode)
                .objectKey(objectKey)
                .partSize(partSizeBytes)
                .totalParts(totalParts)
                .uploadUrl(singleUploadUrl)
                .uploadHeaders(singleHeaders)
                .partUrls(partUrls)
                .expireAt(expireAt)
                .build();
    }

    /**
     * 接收原始二进制流执行 {@code SERVER_PROXY} 单片或分片代理上传。
     *
     * @param uploadToken         上传会话令牌
     * @param partNumber          1-based 分片序号
     * @param contentLengthHeader 请求声明长度（< 0 表示未知分块传输）
     * @param bodyStream          原始请求体流
     * @return 分片上传回执
     */
    public FileUploadPartVO uploadProxyPart(
            String uploadToken,
            int partNumber,
            long contentLengthHeader,
            InputStream bodyStream
    ) {
        Long tenantId = requireTenantId();
        ExtFileUploadSupport.OperatorSnapshot operator = ExtFileUploadSupport.resolveCurrentOperator();

        FileUploadSession session = sessionStore.get(uploadToken);
        if (session == null
                || session.getStatus() != FileUploadSessionStatus.UPLOADING
                || !ExtFileUploadSupport.MODE_SERVER_PROXY.equals(session.getUploadMode())
                || !Objects.equals(session.getTenantId(), tenantId)
                || !Objects.equals(session.getUserId(), operator.userId())) {
            throw new BusinessException(ExtFileResultCode.UPLOAD_SESSION_INVALID);
        }

        int totalParts = session.getTotalParts() != null ? session.getTotalParts() : 0;
        if (partNumber < 1 || partNumber > totalParts) {
            throw new BusinessException(ExtFileResultCode.UPLOAD_PART_INVALID, "上传分片序号越界: " + partNumber);
        }

        long expectedPartSize = computeExpectedPartSize(session, partNumber);
        if (contentLengthHeader >= 0L && contentLengthHeader != expectedPartSize) {
            throw new BusinessException(
                    ExtFileResultCode.UPLOAD_PART_INVALID,
                    "分片字节长度与声明不一致，预期: " + expectedPartSize
            );
        }

        StorageOperations storage = requireStorageOperations();
        ExactLengthInputStream boundedStream = new ExactLengthInputStream(bodyStream, expectedPartSize);
        try {
            if (totalParts == 1) {
                storage.upload(StorageUploadRequest.builder()
                        .path(session.getObjectKey())
                        .inputStream(boundedStream)
                        .contentType(session.getContentType())
                        .size(expectedPartSize)
                        .publicRead(false)
                        .overwrite(true)
                        .build());
            } else {
                storage.uploadChunk(session.getChunkUploadId(), partNumber, boundedStream, expectedPartSize);
            }
        } catch (RuntimeException ex) {
            BusinessException nested = findBusinessException(ex);
            if (nested != null) {
                throw nested;
            }
            if (ex instanceof StorageException storageEx) {
                throw new BusinessException(ExtFileResultCode.FILE_STORAGE_UNAVAILABLE, storageEx.getMsg(), storageEx);
            }
            throw ex;
        }

        sessionStore.markPartUploaded(uploadToken, partNumber, tenantId, operator.userId());
        return FileUploadPartVO.builder()
                .uploadToken(uploadToken)
                .partNumber(partNumber)
                .partSize(expectedPartSize)
                .build();
    }

    /**
     * 原子抢占会话并执行四步 Fail-Closed 安全闸确认，校验全部通过后落库不可变附件台账。
     *
     * @param request 上传确认请求
     * @return 已入库的不可变附件视图
     */
    public ExtFileVO confirmUpload(FileUploadConfirmRequest request) {
        Long tenantId = requireTenantId();
        ExtFileUploadSupport.OperatorSnapshot operator = ExtFileUploadSupport.resolveCurrentOperator();

        // 1. 原子抢占 CONFIRMING 状态并验证租户/操作人归属
        FileUploadSession session = sessionStore.tryAcquireConfirm(
                request.getUploadToken(),
                tenantId,
                operator.userId()
        );
        StorageOperations storage = requireStorageOperations();

        try {
            // 2. 多分片模式下触发存储侧主动列片合并（免除浏览器 ETag CORS 依赖）
            StorageObject mergedObj = null;
            if (session.getTotalParts() != null && session.getTotalParts() > 1) {
                mergedObj = storage.completeChunkedUpload(
                        session.getChunkUploadId(),
                        session.getObjectKey(),
                        session.getTotalParts()
                );
            }

            // 3. 核对存储层真实落盘字节与初始化声明一致
            StorageObject meta = storage.getMetadata(session.getObjectKey());
            if (meta == null || meta.getSize() == null || !Objects.equals(meta.getSize(), session.getFileSize())) {
                throw new BusinessException(
                        ExtFileResultCode.UPLOAD_CONFIRM_FAILED,
                        "对象实际落盘大小与初始化声明不一致"
                );
            }

            // 4. 区间读取前 8KB 头部字节执行魔数一致性与脚本伪装嗅探
            int rangeLen = (int) Math.min(meta.getSize(), ExtFileSecurityGuard.HEADER_SNIFF_BYTES);
            byte[] headerBytes = readObjectHeaderRange(storage, session.getObjectKey(), rangeLen);
            securityGuard.inspectHeaderBytes(session.getOriginalName(), headerBytes, session.getContentType());

            String etag = StringUtils.hasText(meta.getEtag())
                    ? meta.getEtag()
                    : (mergedObj != null ? mergedObj.getEtag() : null);
            String detectedType = StringUtils.hasText(meta.getContentType())
                    ? meta.getContentType()
                    : session.getContentType();

            ExtFile entity = new ExtFile();
            entity.setTenantId(session.getTenantId());
            entity.setOriginalName(session.getOriginalName());
            entity.setObjectKey(session.getObjectKey());
            entity.setStorageType(session.getStorageType());
            entity.setFileExt(session.getFileExt());
            entity.setFileCategory(session.getFileCategory());
            entity.setContentType(detectedType);
            entity.setFileSize(meta.getSize());
            entity.setAccessLevel(session.getAccessLevel());
            entity.setEtag(etag);
            entity.setUploadUserId(session.getUserId());
            entity.setUploadUserName(session.getUserName());
            entity.setBizType(session.getBizType());
            entity.setBizId(session.getBizId());
            entity.setRemark(session.getRemark());

            TenantContextHolder.runWithTenant(tenantId, () -> extFileMapper.insert(entity));
            sessionStore.markCompleted(session.getUploadToken());
            return ExtFileService.toVO(entity);
        } catch (RuntimeException ex) {
            cleanupFailedConfirm(storage, session);
            if (ex instanceof StorageException storageEx) {
                throw new BusinessException(ExtFileResultCode.UPLOAD_CONFIRM_FAILED, storageEx.getMsg(), storageEx);
            }
            throw ex;
        }
    }

    /**
     * 校验归属后主动中止上传会话并清理关联分片或残留对象。
     *
     * @param request 主动中止请求
     */
    public void abortUpload(FileUploadAbortRequest request) {
        Long tenantId = requireTenantId();
        ExtFileUploadSupport.OperatorSnapshot operator = ExtFileUploadSupport.resolveCurrentOperator();

        FileUploadSession session = sessionStore.tryAcquireAbort(
                request.getUploadToken(),
                tenantId,
                operator.userId()
        );
        StorageOperations storage = storageOperationsProvider.getIfAvailable();
        if (storage != null) {
            abortChunkedQuietly(storage, session.getChunkUploadId());
            deleteObjectQuietly(storage, session.getObjectKey());
        }
        sessionStore.delete(session.getUploadToken());
    }

    private List<FileUploadPartUrlVO> presignAllParts(
            StorageOperations storage,
            String objectKey,
            String chunkUploadId,
            int totalParts
    ) {
        List<FileUploadPartUrlVO> partUrls = new ArrayList<>(totalParts);
        for (int partNumber = 1; partNumber <= totalParts; partNumber++) {
            PresignedUrl presigned = storage.getPresignedUploadPartUrl(
                    objectKey,
                    chunkUploadId,
                    partNumber,
                    extFileProperties.getPresignedUploadTtl()
            );
            partUrls.add(FileUploadPartUrlVO.builder()
                    .partNumber(partNumber)
                    .uploadUrl(presigned.getUrl())
                    .headers(ExtFileUploadSupport.sanitizePresignedHeaders(presigned.getHeaders()))
                    .build());
        }
        return partUrls;
    }

    private byte[] readObjectHeaderRange(StorageOperations storage, String objectKey, int length) {
        try (InputStream in = storage.download(objectKey, 0L, length);
             ByteArrayOutputStream out = new ByteArrayOutputStream(length)) {
            byte[] buffer = new byte[Math.min(READ_BUFFER_SIZE, Math.max(1, length))];
            int read;
            while ((read = in.read(buffer)) != -1) {
                out.write(buffer, 0, read);
                if (out.size() >= length) {
                    break;
                }
            }
            return out.toByteArray();
        } catch (IOException ex) {
            throw new BusinessException(ExtFileResultCode.UPLOAD_CONFIRM_FAILED, "读取对象头部魔数区间失败", ex);
        }
    }

    private void cleanupFailedConfirm(StorageOperations storage, FileUploadSession session) {
        if (storage != null) {
            abortChunkedQuietly(storage, session.getChunkUploadId());
            deleteObjectQuietly(storage, session.getObjectKey());
        }
        try {
            sessionStore.delete(session.getUploadToken());
        } catch (RuntimeException cleanupEx) {
            log.warn("confirm 失败后清理上传会话异常: uploadToken={}", session.getUploadToken(), cleanupEx);
        }
    }

    private static void abortChunkedQuietly(StorageOperations storage, String chunkUploadId) {
        if (!StringUtils.hasText(chunkUploadId)) {
            return;
        }
        try {
            storage.abortChunkedUpload(chunkUploadId);
        } catch (RuntimeException ex) {
            log.warn("中止分片上传任务异常（已忽略）: chunkUploadId={}", chunkUploadId, ex);
        }
    }

    private static void deleteObjectQuietly(StorageOperations storage, String objectKey) {
        if (!StringUtils.hasText(objectKey)) {
            return;
        }
        try {
            storage.delete(objectKey);
        } catch (RuntimeException ex) {
            log.warn("清理存储对象异常（已忽略）: objectKey={}", objectKey, ex);
        }
    }

    private static int calculateTotalParts(long fileSize, long partSizeBytes) {
        return (int) ((fileSize + partSizeBytes - 1L) / partSizeBytes);
    }

    private static long computeExpectedPartSize(FileUploadSession session, int partNumber) {
        int totalParts = session.getTotalParts();
        long partSize = session.getPartSize();
        if (partNumber < totalParts) {
            return partSize;
        }
        return session.getFileSize() - partSize * (totalParts - 1L);
    }

    private static BusinessException findBusinessException(Throwable throwable) {
        Throwable cursor = throwable;
        while (cursor != null) {
            if (cursor instanceof BusinessException be) {
                return be;
            }
            cursor = cursor.getCause();
        }
        return null;
    }

    private Long requireTenantId() {
        return ExtFileContextSupport.requireEffectiveTenantId(tenantPropertiesProvider.getIfAvailable());
    }

    private StorageOperations requireStorageOperations() {
        StorageOperations storage = storageOperationsProvider.getIfAvailable();
        if (storage == null) {
            throw new BusinessException(ExtFileResultCode.FILE_STORAGE_UNAVAILABLE, "对象存储服务未启用");
        }
        return storage;
    }

    private String resolveStorageType() {
        StorageProperties props = storagePropertiesProvider != null ? storagePropertiesProvider.getIfAvailable() : null;
        return props != null && StringUtils.hasText(props.getType()) ? props.getType().trim().toLowerCase() : "s3";
    }
}
