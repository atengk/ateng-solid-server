package io.github.atengk.solid.ext.taskcenter.service;

import io.github.atengk.boot.core.exception.BusinessException;
import io.github.atengk.boot.storage.exception.StorageException;
import io.github.atengk.boot.storage.exception.StorageResultCode;
import io.github.atengk.boot.storage.model.PresignedUploadRequest;
import io.github.atengk.boot.storage.model.PresignedUrl;
import io.github.atengk.boot.storage.model.StorageObject;
import io.github.atengk.boot.storage.model.StorageUploadRequest;
import io.github.atengk.boot.storage.properties.StorageProperties;
import io.github.atengk.boot.storage.template.StorageOperations;
import io.github.atengk.solid.common.spi.task.SolidAsyncTaskHandler;
import io.github.atengk.solid.ext.taskcenter.engine.TaskHandlerRegistry;
import io.github.atengk.solid.ext.taskcenter.enums.ExtTaskCenterResultCode;
import io.github.atengk.solid.ext.taskcenter.properties.SolidExtTaskCenterProperties;
import io.github.atengk.solid.ext.taskcenter.request.TaskUploadInitRequest;
import io.github.atengk.solid.ext.taskcenter.session.TaskUploadSession;
import io.github.atengk.solid.ext.taskcenter.session.TaskUploadSessionStore;
import io.github.atengk.solid.ext.taskcenter.support.ExactLengthTaskInputStream;
import io.github.atengk.solid.ext.taskcenter.support.TaskContextSupport;
import io.github.atengk.solid.ext.taskcenter.support.TaskObjectKeySupport;
import io.github.atengk.solid.ext.taskcenter.support.TaskOperatorContext;
import io.github.atengk.solid.ext.taskcenter.support.TaskUploadSecurityGuard;
import io.github.atengk.solid.ext.taskcenter.vo.TaskUploadInitVO;
import io.github.atengk.solid.ext.taskcenter.vo.TaskUploadPartUrlVO;
import io.github.atengk.solid.ext.taskcenter.vo.TaskUploadPartVO;
import io.github.atengk.solid.system.api.dto.ActorExecutionCheckDTO;
import io.github.atengk.solid.system.api.service.RemotePermissionService;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.util.CollectionUtils;
import org.springframework.util.StringUtils;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;

/**
 * 异步任务导入源文件三模自适应上传与提交期一步原子消费安全闸服务。
 *
 * @author Ateng
 * @since 2026-12-15
 */
@Slf4j
@RequiredArgsConstructor
public class TaskUploadService {

    private static final int READ_BUFFER_SIZE = 4096;

    private final SolidExtTaskCenterProperties properties;
    private final TaskHandlerRegistry handlerRegistry;
    private final TaskUploadSecurityGuard securityGuard;
    private final TaskUploadSessionStore sessionStore;
    private final ObjectProvider<StorageOperations> storageOperationsProvider;
    private final ObjectProvider<StorageProperties> storagePropertiesProvider;
    private final ObjectProvider<RemotePermissionService> remotePermissionServiceProvider;
    private final Clock clock;

    /**
     * 初始化异步导入源文件上传会话，裁决 S3 单直传、S3 分片直传或服务端流式代理。
     *
     * @param operator 当前操作人及工作租户身份上下文
     * @param request  上传初始化声明请求
     * @return 会话令牌与调度信息视图
     */
    public TaskUploadInitVO initUpload(TaskOperatorContext operator, TaskUploadInitRequest request) {
        // 1. 校验目标处理器存在、接受源文件且当前用户实时保有业务权限
        SolidAsyncTaskHandler handler = handlerRegistry.getRequired(request != null ? request.getTaskCode() : null);
        if (!handler.isSourceFileRequired() || CollectionUtils.isEmpty(handler.getAllowedSourceExtensions())) {
            throw new BusinessException(
                    ExtTaskCenterResultCode.TASK_PARAMS_INVALID, "该异步任务不需要也不允许上传源文件");
        }
        assertOperatorHasPermission(operator, handler.getRequiredPermission());

        // 2. 校验文件大小边界、路径安全、允许后缀及安全 MIME
        long effectiveMaxBytes = Math.min(properties.getMaxFileSize().toBytes(), handler.getMaxSourceFileBytes());
        Long fileSize = request != null ? request.getFileSize() : null;
        if (fileSize == null || fileSize < 1L) {
            throw new BusinessException(
                    ExtTaskCenterResultCode.TASK_PARAMS_INVALID, "导入源文件大小必须至少为 1 字节");
        }
        if (fileSize > effectiveMaxBytes) {
            throw new BusinessException(
                    ExtTaskCenterResultCode.TASK_UPLOAD_FILE_TOO_LARGE,
                    "导入源文件大小超过上限 (" + effectiveMaxBytes + " 字节)"
            );
        }
        TaskUploadSecurityGuard.ValidatedInitFile validated = securityGuard.validateInit(
                request.getOriginalName(),
                request.getContentType(),
                handler.getAllowedSourceExtensions()
        );

        // 3. 裁决传输协议并签发单直传 / 分片直传或初始化服务端分片代理会话
        StorageOperations storage = requireStorageOperations();
        String storageType = resolveStorageType();
        String effectiveMode = TaskObjectKeySupport.resolveEffectiveUploadMode(properties, storageType, fileSize);
        String uploadToken = UUID.randomUUID().toString().replace("-", "");
        LocalDate today = LocalDate.now(clock.withZone(TaskContextSupport.SHANGHAI_ZONE));
        String objectKey = TaskObjectKeySupport.generateInputObjectKey(
                operator.effectiveTenantId(), uploadToken, validated.fileExt(), today);

        long partSizeBytes;
        int totalParts;
        String multipartUploadId = null;
        String singleUploadUrl = null;
        Map<String, String> singleHeaders = Collections.emptyMap();
        List<TaskUploadPartUrlVO> partUrls = Collections.emptyList();

        if (TaskObjectKeySupport.MODE_PRESIGNED_SINGLE.equals(effectiveMode)) {
            partSizeBytes = fileSize;
            totalParts = 1;
            try {
                PresignedUrl presigned = storage.getPresignedUploadUrl(
                        PresignedUploadRequest.builder()
                                .path(objectKey)
                                .duration(properties.getPresignedUploadTtl())
                                .contentType(validated.contentType())
                                .contentLength(fileSize)
                                .build()
                );
                singleUploadUrl = presigned.getUrl();
                singleHeaders = TaskObjectKeySupport.sanitizePresignedHeaders(presigned.getHeaders());
            } catch (StorageException ex) {
                throw new BusinessException(ExtTaskCenterResultCode.TASK_UPLOAD_STORAGE_VERIFY_FAILED, ex.getMsg(), ex);
            }
        } else if (TaskObjectKeySupport.MODE_PRESIGNED_MULTIPART.equals(effectiveMode)) {
            partSizeBytes = properties.getPartSize().toBytes();
            totalParts = calculateTotalParts(fileSize, partSizeBytes);
            try {
                multipartUploadId = storage.initiateChunkedUpload(objectKey);
                partUrls = presignAllParts(storage, objectKey, multipartUploadId, totalParts);
            } catch (RuntimeException ex) {
                abortChunkedQuietly(storage, multipartUploadId);
                if (ex instanceof StorageException storageEx) {
                    throw new BusinessException(
                            ExtTaskCenterResultCode.TASK_UPLOAD_STORAGE_VERIFY_FAILED, storageEx.getMsg(), storageEx);
                }
                throw ex;
            }
        } else {
            partSizeBytes = properties.resolveEffectiveProxyPartSizeBytes();
            totalParts = calculateTotalParts(fileSize, partSizeBytes);
            if (totalParts > 1) {
                try {
                    multipartUploadId = storage.initiateChunkedUpload(objectKey);
                } catch (StorageException ex) {
                    throw new BusinessException(
                            ExtTaskCenterResultCode.TASK_UPLOAD_STORAGE_VERIFY_FAILED, ex.getMsg(), ex);
                }
            }
        }

        TaskUploadSession session = TaskUploadSession.builder()
                .uploadToken(uploadToken)
                .tenantId(operator.effectiveTenantId())
                .operatorUserId(operator.userId())
                .operatorUsername(operator.username())
                .taskCode(handler.getTaskCode())
                .originalName(validated.originalName())
                .objectKey(objectKey)
                .storageType(storageType)
                .fileExt(validated.fileExt())
                .contentType(validated.contentType())
                .declaredSize(fileSize)
                .uploadMode(effectiveMode)
                .partSize(partSizeBytes)
                .totalParts(totalParts)
                .multipartUploadId(multipartUploadId)
                .build();

        try {
            sessionStore.create(session, properties.getUploadSessionTtl());
        } catch (RuntimeException ex) {
            abortChunkedQuietly(storage, multipartUploadId);
            throw ex;
        }

        LocalDateTime expireAt = LocalDateTime.ofInstant(
                Instant.ofEpochMilli(session.getExpireAtEpochMs()),
                TaskContextSupport.SHANGHAI_ZONE
        );
        return TaskUploadInitVO.builder()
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
     * @param operator            当前操作人及工作租户身份上下文
     * @param uploadToken         上传会话令牌
     * @param partNumber          1-based 分片序号
     * @param contentLengthHeader 请求声明长度（小于 0 表示未知分块传输）
     * @param bodyStream          原始 HTTP 请求体流
     * @return 分片上传回执
     */
    public TaskUploadPartVO uploadProxyPart(
            TaskOperatorContext operator,
            String uploadToken,
            int partNumber,
            long contentLengthHeader,
            InputStream bodyStream
    ) {
        TaskUploadSession session = sessionStore.get(uploadToken);
        if (session == null
                || !Objects.equals(session.getTenantId(), operator.effectiveTenantId())
                || !Objects.equals(session.getOperatorUserId(), operator.userId())) {
            throw new BusinessException(ExtTaskCenterResultCode.TASK_UPLOAD_SESSION_NOT_FOUND);
        }
        if (session.getStatus() != io.github.atengk.solid.ext.taskcenter.session.TaskUploadSessionStatus.INIT) {
            throw new BusinessException(ExtTaskCenterResultCode.TASK_UPLOAD_SESSION_CONFLICT);
        }
        if (!TaskObjectKeySupport.MODE_SERVER_PROXY.equals(session.getUploadMode())) {
            throw new BusinessException(
                    ExtTaskCenterResultCode.TASK_UPLOAD_PART_INVALID, "当前上传会话未使用服务端代理模式");
        }

        int totalParts = session.getTotalParts() != null ? session.getTotalParts() : 0;
        if (partNumber < 1 || partNumber > totalParts) {
            throw new BusinessException(
                    ExtTaskCenterResultCode.TASK_UPLOAD_PART_INVALID, "上传分片序号越界: " + partNumber);
        }

        long expectedPartSize = computeExpectedPartSize(session, partNumber);
        if (contentLengthHeader >= 0L && contentLengthHeader != expectedPartSize) {
            throw new BusinessException(
                    ExtTaskCenterResultCode.TASK_UPLOAD_PART_INVALID,
                    "分片字节长度与声明不一致，预期: " + expectedPartSize
            );
        }

        StorageOperations storage = requireStorageOperations();
        ExactLengthTaskInputStream boundedStream = new ExactLengthTaskInputStream(bodyStream, expectedPartSize);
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
                storage.uploadChunk(session.getMultipartUploadId(), partNumber, boundedStream, expectedPartSize);
            }
        } catch (RuntimeException ex) {
            BusinessException nested = findBusinessException(ex);
            if (nested != null) {
                throw nested;
            }
            StorageException storageEx = findStorageException(ex);
            if (storageEx != null) {
                throw translateUploadProxyStorageException(operator, uploadToken, storageEx);
            }
            throw ex;
        }

        sessionStore.markPartUploaded(uploadToken, partNumber, operator.effectiveTenantId(), operator.userId());
        return TaskUploadPartVO.builder()
                .uploadToken(uploadToken)
                .partNumber(partNumber)
                .partSize(expectedPartSize)
                .build();
    }

    /**
     * 校验归属后幂等中止上传会话、取消未决分片并清理残留对象。
     *
     * @param operator    当前操作人上下文
     * @param uploadToken 上传会话令牌
     */
    public void abortUpload(TaskOperatorContext operator, String uploadToken) {
        TaskUploadSession session = sessionStore.tryAcquireAbort(
                uploadToken,
                operator.effectiveTenantId(),
                operator.userId()
        );
        if (session == null) {
            return;
        }
        StorageOperations storage = storageOperationsProvider != null ? storageOperationsProvider.getIfAvailable() : null;
        if (storage != null) {
            abortChunkedQuietly(storage, session.getMultipartUploadId());
            deleteObjectQuietly(storage, session.getObjectKey());
        }
        sessionStore.delete(session.getUploadToken());
    }

    /**
     * 在提交任务入口执行“一步消费上传令牌”四步安全闸：
     * 1) 原子抢占会话并绑定用户/租户/taskCode；
     * 2) 分片模式下触发服务端列片合并；
     * 3) 真实落盘字节与声明大小/上限核对；
     * 4) 读取前 8KB 执行魔数一致性与脚本伪装嗅探（失败即刻删对象拒单）。
     *
     * @param operator    当前操作人上下文
     * @param handler     目标任务处理器
     * @param uploadToken 待消费的上传会话令牌
     * @return 核验通过后的源文件元数据快照
     */
    public ConsumedSourceFile consumeForTaskSubmission(
            TaskOperatorContext operator,
            SolidAsyncTaskHandler handler,
            String uploadToken
    ) {
        // 1. 原子抢占上传会话（防双消费并发竞态及跨用户/跨任务令牌复用）
        TaskUploadSession session = sessionStore.tryAcquireConsume(
                uploadToken,
                operator.effectiveTenantId(),
                operator.userId(),
                handler.getTaskCode()
        );
        StorageOperations storage = requireStorageOperations();

        try {
            // 2. 分片上传模式下校片或执行服务端合并
            int totalParts = session.getTotalParts() != null ? session.getTotalParts() : 1;
            if (!TaskObjectKeySupport.MODE_PRESIGNED_SINGLE.equals(session.getUploadMode()) && totalParts > 1) {
                if (TaskObjectKeySupport.MODE_SERVER_PROXY.equals(session.getUploadMode())
                        && (session.getUploadedParts() == null || session.getUploadedParts().size() < totalParts)) {
                    throw new BusinessException(
                            ExtTaskCenterResultCode.TASK_UPLOAD_STORAGE_VERIFY_FAILED,
                            "尚有代理分片未上传完成"
                    );
                }
                storage.completeChunkedUpload(session.getMultipartUploadId(), session.getObjectKey(), totalParts);
            }

            // 3. 核对存储侧实际落盘字节数与声明一致且不超过上限
            StorageObject meta = storage.getMetadata(session.getObjectKey());
            if (meta == null || meta.getSize() == null || !Objects.equals(meta.getSize(), session.getDeclaredSize())) {
                throw new BusinessException(
                        ExtTaskCenterResultCode.TASK_UPLOAD_STORAGE_VERIFY_FAILED,
                        "存储对象实际字节大小与上传声明不一致"
                );
            }
            long effectiveMaxBytes = Math.min(properties.getMaxFileSize().toBytes(), handler.getMaxSourceFileBytes());
            if (meta.getSize() <= 0L || meta.getSize() > effectiveMaxBytes) {
                throw new BusinessException(
                        ExtTaskCenterResultCode.TASK_UPLOAD_FILE_TOO_LARGE,
                        "存储对象实际字节数超出上限"
                );
            }

            // 4. 区间读取前 8KB 执行魔数一致性与脚本伪装嗅探
            int rangeLen = (int) Math.min(meta.getSize(), TaskUploadSecurityGuard.HEADER_SNIFF_BYTES);
            byte[] headerBytes = readObjectHeaderRange(storage, session.getObjectKey(), rangeLen);
            securityGuard.inspectHeaderBytes(
                    session.getOriginalName(),
                    handler.getAllowedSourceExtensions(),
                    headerBytes,
                    session.getContentType()
            );

            sessionStore.delete(session.getUploadToken());
            return new ConsumedSourceFile(session.getObjectKey(), session.getOriginalName(), meta.getSize());
        } catch (RuntimeException ex) {
            cleanupFailedConsume(storage, session);
            if (ex instanceof StorageException storageEx) {
                throw new BusinessException(
                        ExtTaskCenterResultCode.TASK_UPLOAD_STORAGE_VERIFY_FAILED, storageEx.getMsg(), storageEx);
            }
            throw ex;
        }
    }

    /**
     * 静默清理已消费或终态任务的源文件存储对象。
     *
     * @param objectKey 对象存储相对键
     * @return 成功或无需清理返回 {@code true}，存储不可用或删片异常返回 {@code false}
     */
    public boolean deleteSourceObjectQuietly(String objectKey) {
        if (!StringUtils.hasText(objectKey)) {
            return true;
        }
        StorageOperations storage = storageOperationsProvider != null ? storageOperationsProvider.getIfAvailable() : null;
        if (storage == null) {
            return false;
        }
        try {
            return storage.delete(objectKey);
        } catch (RuntimeException ex) {
            log.warn("清理任务导入源文件异常（将由低峰补扫兜底）: objectKey={}", objectKey, ex);
            return false;
        }
    }

    private void assertOperatorHasPermission(TaskOperatorContext operator, String requiredPermission) {
        if (!StringUtils.hasText(requiredPermission)) {
            return;
        }
        RemotePermissionService permissionService = remotePermissionServiceProvider != null
                ? remotePermissionServiceProvider.getIfAvailable()
                : null;
        if (permissionService == null) {
            throw new BusinessException(ExtTaskCenterResultCode.TASK_PERMISSION_DENIED);
        }
        ActorExecutionCheckDTO check = permissionService.checkActorExecution(
                operator.ownerTenantId(),
                operator.effectiveTenantId(),
                operator.userId(),
                requiredPermission
        );
        if (check == null || !check.userActive() || !check.permitted()) {
            throw new BusinessException(
                    ExtTaskCenterResultCode.TASK_PERMISSION_DENIED,
                    "缺少任务所需的业务权限: " + requiredPermission
            );
        }
    }

    private List<TaskUploadPartUrlVO> presignAllParts(
            StorageOperations storage,
            String objectKey,
            String multipartUploadId,
            int totalParts
    ) {
        List<TaskUploadPartUrlVO> partUrls = new ArrayList<>(totalParts);
        for (int partNumber = 1; partNumber <= totalParts; partNumber++) {
            PresignedUrl presigned = storage.getPresignedUploadPartUrl(
                    objectKey,
                    multipartUploadId,
                    partNumber,
                    properties.getPresignedUploadTtl()
            );
            partUrls.add(TaskUploadPartUrlVO.builder()
                    .partNumber(partNumber)
                    .uploadUrl(presigned.getUrl())
                    .headers(TaskObjectKeySupport.sanitizePresignedHeaders(presigned.getHeaders()))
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
                int remaining = length - out.size();
                if (remaining <= 0) {
                    break;
                }
                out.write(buffer, 0, Math.min(read, remaining));
            }
            return out.toByteArray();
        } catch (IOException ex) {
            throw new BusinessException(
                    ExtTaskCenterResultCode.TASK_UPLOAD_STORAGE_VERIFY_FAILED, "读取对象头部魔数区间失败", ex);
        }
    }

    private void cleanupFailedConsume(StorageOperations storage, TaskUploadSession session) {
        if (storage != null) {
            abortChunkedQuietly(storage, session.getMultipartUploadId());
            deleteObjectQuietly(storage, session.getObjectKey());
        }
        try {
            sessionStore.delete(session.getUploadToken());
        } catch (RuntimeException cleanupEx) {
            log.warn("一步消费安全闸失败后清理会话异常: uploadToken={}", session.getUploadToken(), cleanupEx);
        }
    }

    private static void abortChunkedQuietly(StorageOperations storage, String multipartUploadId) {
        if (!StringUtils.hasText(multipartUploadId)) {
            return;
        }
        try {
            storage.abortChunkedUpload(multipartUploadId);
        } catch (RuntimeException ex) {
            log.warn("中止分片上传异常（已忽略）: multipartUploadId={}", multipartUploadId, ex);
        }
    }

    private static void deleteObjectQuietly(StorageOperations storage, String objectKey) {
        if (!StringUtils.hasText(objectKey)) {
            return;
        }
        try {
            storage.delete(objectKey);
        } catch (RuntimeException ex) {
            log.warn("清理源文件对象异常（已忽略）: objectKey={}", objectKey, ex);
        }
    }

    private static int calculateTotalParts(long fileSize, long partSizeBytes) {
        return (int) ((fileSize + partSizeBytes - 1L) / partSizeBytes);
    }

    private static long computeExpectedPartSize(TaskUploadSession session, int partNumber) {
        int totalParts = session.getTotalParts();
        long partSize = session.getPartSize();
        if (partNumber < totalParts) {
            return partSize;
        }
        return session.getDeclaredSize() - partSize * (totalParts - 1L);
    }

    private BusinessException translateUploadProxyStorageException(
            TaskOperatorContext operator,
            String uploadToken,
            StorageException storageEx
    ) {
        Integer code = storageEx.getCode();
        if (Objects.equals(code, StorageResultCode.STORAGE_FILE_TYPE_MISMATCH.getCode())
                || Objects.equals(code, StorageResultCode.STORAGE_FILE_NOT_ALLOWED.getCode())) {
            abortUploadQuietly(operator, uploadToken);
            return new BusinessException(
                    ExtTaskCenterResultCode.TASK_UPLOAD_FILE_TYPE_INVALID, storageEx.getMsg(), storageEx);
        }
        if (Objects.equals(code, StorageResultCode.STORAGE_SIZE_EXCEEDED.getCode())) {
            abortUploadQuietly(operator, uploadToken);
            return new BusinessException(
                    ExtTaskCenterResultCode.TASK_UPLOAD_FILE_TOO_LARGE, storageEx.getMsg(), storageEx);
        }
        return new BusinessException(
                ExtTaskCenterResultCode.TASK_UPLOAD_STORAGE_VERIFY_FAILED, storageEx.getMsg(), storageEx);
    }

    private void abortUploadQuietly(TaskOperatorContext operator, String uploadToken) {
        try {
            abortUpload(operator, uploadToken);
        } catch (RuntimeException cleanupEx) {
            log.warn("代理上传校验失败后清理会话异常: uploadToken={}", uploadToken, cleanupEx);
        }
    }

    private static BusinessException findBusinessException(Throwable throwable) {
        Throwable cursor = throwable;
        while (cursor != null) {
            if (cursor instanceof BusinessException be && !(cursor instanceof StorageException)) {
                return be;
            }
            cursor = cursor.getCause();
        }
        return null;
    }

    private static StorageException findStorageException(Throwable throwable) {
        Throwable cursor = throwable;
        while (cursor != null) {
            if (cursor instanceof StorageException se) {
                return se;
            }
            cursor = cursor.getCause();
        }
        return null;
    }

    private StorageOperations requireStorageOperations() {
        StorageOperations storage = storageOperationsProvider != null ? storageOperationsProvider.getIfAvailable() : null;
        if (storage == null) {
            throw new BusinessException(
                    ExtTaskCenterResultCode.TASK_UPLOAD_STORAGE_VERIFY_FAILED, "对象存储服务未启用");
        }
        return storage;
    }

    private String resolveStorageType() {
        StorageProperties props = storagePropertiesProvider != null ? storagePropertiesProvider.getIfAvailable() : null;
        return props != null && StringUtils.hasText(props.getType()) ? props.getType().trim().toLowerCase() : "s3";
    }

    /**
     * 通过四步安全闸校验后的源文件元数据。
     *
     * @param objectKey 对象存储相对键
     * @param filename  净化后的原始文件名
     * @param fileSize  真实落盘字节大小
     */
    public record ConsumedSourceFile(String objectKey, String filename, long fileSize) {
    }
}
