package io.github.atengk.solid.ext.workflow.attachment;

import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import io.github.atengk.boot.core.exception.BusinessException;
import io.github.atengk.boot.core.util.IdUtil;
import io.github.atengk.boot.storage.exception.StorageException;
import io.github.atengk.boot.storage.exception.StorageResultCode;
import io.github.atengk.boot.storage.model.PresignedDownloadRequest;
import io.github.atengk.boot.storage.model.PresignedUploadRequest;
import io.github.atengk.boot.storage.model.PresignedUrl;
import io.github.atengk.boot.storage.model.StorageObject;
import io.github.atengk.boot.storage.model.StorageUploadRequest;
import io.github.atengk.boot.storage.properties.StorageProperties;
import io.github.atengk.boot.storage.template.StorageOperations;
import io.github.atengk.boot.workflow.enums.FieldPermission;
import io.github.atengk.boot.workflow.model.domain.ProcessDefinitionVersion;
import io.github.atengk.boot.workflow.model.domain.ProcessInstance;
import io.github.atengk.boot.workflow.spi.repository.ProcessDefinitionVersionRepository;
import io.github.atengk.boot.workflow.spi.repository.ProcessInstanceRepository;
import io.github.atengk.solid.ext.workflow.api.enums.WorkflowAttachmentUploadMode;
import io.github.atengk.solid.ext.workflow.api.properties.SolidExtWorkflowProperties;
import io.github.atengk.solid.ext.workflow.api.result.ExtWorkflowResultCode;
import io.github.atengk.solid.ext.workflow.entity.ExtWfAttachment;
import io.github.atengk.solid.ext.workflow.enums.WorkflowAttachmentStatus;
import io.github.atengk.solid.ext.workflow.mapper.ExtWfAttachmentMapper;
import io.github.atengk.solid.ext.workflow.security.WorkflowFormReadMasker;
import io.github.atengk.solid.ext.workflow.security.WorkflowInstanceAccessGuard;
import io.github.atengk.solid.ext.workflow.security.WorkflowParticipantView;
import io.github.atengk.solid.ext.workflow.support.WorkflowContextSupport;
import io.github.atengk.solid.ext.workflow.validator.WorkflowDefinitionValidator;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.util.CollectionUtils;
import org.springframework.util.StringUtils;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;

/**
 * 审批附件受控上传、{@code DRAFT -> BOUND} CAS 事务防嫁接绑定与防越权现签下载服务。
 * <p>
 * 物理零耦合 {@code ext-file}，直接基于内核 {@link StorageOperations} 实现三模自适应上传，
 * 守护核心服务 {@code 5MB} Multipart 限额，通过 {@code ext_wf_attachment} 台账闭环拦截跨人/跨实例盗链。
 * </p>
 *
 * @author Ateng
 * @since 2026-12-15
 */
@Slf4j
@RequiredArgsConstructor
public class WorkflowAttachmentService {

    private static final int READ_BUFFER_SIZE = 4096;

    private final SolidExtWorkflowProperties properties;
    private final WorkflowAttachmentSecurityGuard securityGuard;
    private final WorkflowAttachmentUploadSessionStore sessionStore;
    private final ExtWfAttachmentMapper attachmentMapper;
    private final ProcessInstanceRepository instanceRepository;
    private final ProcessDefinitionVersionRepository versionRepository;
    private final WorkflowInstanceAccessGuard accessGuard;
    private final WorkflowFormReadMasker formReadMasker;
    private final ObjectProvider<StorageOperations> storageOperationsProvider;
    private final ObjectProvider<StorageProperties> storagePropertiesProvider;
    private final Clock clock;

    /**
     * 初始化审批附件上传会话（拒绝观察态、校验白名单扩展名与大小、裁决三模直传或分片代理）。
     *
     * @param tenantId         当前生效工作租户主键
     * @param ownerTenantId    登录用户自身归属租户主键
     * @param uploaderId       当前操作人用户主键
     * @param fileName         原始文件名
     * @param fileSize         文件声明字节大小
     * @param contentType      客户端声明 MIME 类型（可空）
     * @return 上传会话令牌与直传/分片调度信息
     */
    public WorkflowAttachmentInitResult initUpload(
            Long tenantId,
            Long ownerTenantId,
            Long uploaderId,
            String fileName,
            Long fileSize,
            String contentType
    ) {
        WorkflowContextSupport.assertNotObservationForPersonalAction(ownerTenantId, tenantId);
        if (tenantId == null || uploaderId == null || uploaderId <= 0L) {
            throw new BusinessException(ExtWorkflowResultCode.WORKFLOW_PARAM_INVALID, "上传租户或操作人身份不合法");
        }
        WorkflowAttachmentSecurityGuard.ValidatedAttachmentInit validated =
                securityGuard.validateInit(fileName, contentType, fileSize);

        StorageOperations storage = requireStorageOperations();
        String storageType = resolveStorageType();
        String effectiveMode = resolveEffectiveUploadMode(storageType, fileSize);
        String uploadToken = UUID.randomUUID().toString().replace("-", "");
        Long attachmentId = IdUtil.getSnowflakeNextId();
        LocalDate today = LocalDate.now(clock.withZone(WorkflowContextSupport.SHANGHAI_ZONE));
        String objectKey = WorkflowAttachmentSecurityGuard.generateObjectKey(
                tenantId, attachmentId, validated.fileExt(), today);

        Duration sessionTtl = properties.getAttachment().getUploadSessionTtl();
        long partSizeBytes;
        int totalParts;
        String storageUploadId = null;
        String singleUploadUrl = null;
        Map<String, String> singleHeaders = Collections.emptyMap();
        List<WorkflowAttachmentInitResult.PartPresignedUrl> partUrls = Collections.emptyList();

        if (WorkflowAttachmentSecurityGuard.MODE_PRESIGNED_SINGLE.equals(effectiveMode)) {
            partSizeBytes = fileSize;
            totalParts = 1;
            try {
                PresignedUrl presigned = storage.getPresignedUploadUrl(
                        PresignedUploadRequest.builder()
                                .path(objectKey)
                                .duration(sessionTtl)
                                .contentType(validated.contentType())
                                .contentLength(fileSize)
                                .build()
                );
                singleUploadUrl = presigned.getUrl();
                singleHeaders = WorkflowAttachmentSecurityGuard.sanitizePresignedHeaders(presigned.getHeaders());
            } catch (StorageException ex) {
                throw new BusinessException(ExtWorkflowResultCode.ATTACHMENT_STORAGE_ERROR, ex.getMsg(), ex);
            }
        } else if (WorkflowAttachmentSecurityGuard.MODE_PRESIGNED_MULTIPART.equals(effectiveMode)) {
            partSizeBytes = properties.getAttachment().resolveEffectivePartSizeBytes(false);
            totalParts = calculateTotalParts(fileSize, partSizeBytes);
            try {
                storageUploadId = storage.initiateChunkedUpload(objectKey);
                partUrls = presignAllParts(storage, objectKey, storageUploadId, totalParts, sessionTtl);
            } catch (RuntimeException ex) {
                abortChunkedQuietly(storage, storageUploadId);
                if (ex instanceof StorageException storageEx) {
                    throw new BusinessException(ExtWorkflowResultCode.ATTACHMENT_STORAGE_ERROR, storageEx.getMsg(), storageEx);
                }
                throw ex;
            }
        } else {
            partSizeBytes = properties.getAttachment().resolveEffectivePartSizeBytes(true);
            totalParts = calculateTotalParts(fileSize, partSizeBytes);
            if (totalParts > 1) {
                try {
                    storageUploadId = storage.initiateChunkedUpload(objectKey);
                } catch (StorageException ex) {
                    throw new BusinessException(ExtWorkflowResultCode.ATTACHMENT_STORAGE_ERROR, ex.getMsg(), ex);
                }
            }
        }

        WorkflowAttachmentUploadSession session = WorkflowAttachmentUploadSession.builder()
                .uploadToken(uploadToken)
                .tenantId(tenantId)
                .uploaderId(uploaderId)
                .attachmentId(attachmentId)
                .objectKey(objectKey)
                .fileName(validated.originalName())
                .fileExt(validated.fileExt())
                .contentType(validated.contentType())
                .expectedSize(fileSize)
                .partSize(partSizeBytes)
                .totalParts(totalParts)
                .uploadMode(effectiveMode)
                .storageUploadId(storageUploadId)
                .build();

        try {
            sessionStore.create(session, sessionTtl);
        } catch (RuntimeException ex) {
            abortChunkedQuietly(storage, storageUploadId);
            throw ex;
        }

        LocalDateTime expireAt = LocalDateTime.ofInstant(
                Instant.ofEpochMilli(session.getExpireAtEpochMs()),
                WorkflowContextSupport.SHANGHAI_ZONE
        );
        return new WorkflowAttachmentInitResult(
                uploadToken,
                effectiveMode,
                partSizeBytes,
                totalParts,
                singleUploadUrl,
                singleHeaders,
                partUrls,
                expireAt
        );
    }

    /**
     * 接收 {@code SERVER_PROXY} 模式下的原始二进制流分片并精确核对长度上限（守护 core 5MB 限额）。
     *
     * @param tenantId            工作租户主键
     * @param uploaderId          上传人用户主键
     * @param uploadToken         上传会话令牌
     * @param partNumber          1-based 分片序号
     * @param contentLengthHeader 请求声明字节数（小于 0 表示未知分块流）
     * @param bodyStream          原始请求体流
     */
    public void uploadProxyPart(
            Long tenantId,
            Long uploaderId,
            String uploadToken,
            int partNumber,
            long contentLengthHeader,
            InputStream bodyStream
    ) {
        WorkflowAttachmentUploadSession session = sessionStore.get(uploadToken);
        if (session == null
                || !Objects.equals(session.getTenantId(), tenantId)
                || !Objects.equals(session.getUploaderId(), uploaderId)) {
            throw new BusinessException(ExtWorkflowResultCode.ATTACHMENT_UPLOAD_INVALID, "上传会话不存在或无权操作");
        }
        if (!"INIT".equals(session.getStatus())) {
            throw new BusinessException(ExtWorkflowResultCode.ATTACHMENT_UPLOAD_INVALID, "上传会话状态不允许写入分片");
        }
        if (!WorkflowAttachmentSecurityGuard.MODE_SERVER_PROXY.equals(session.getUploadMode())) {
            throw new BusinessException(
                    ExtWorkflowResultCode.ATTACHMENT_UPLOAD_PART_INVALID, "当前上传会话未使用服务端代理模式");
        }
        int totalParts = session.getTotalParts() != null ? session.getTotalParts() : 0;
        if (partNumber < 1 || partNumber > totalParts) {
            throw new BusinessException(
                    ExtWorkflowResultCode.ATTACHMENT_UPLOAD_PART_INVALID, "分片序号越界: " + partNumber);
        }
        long expectedPartSize = computeExpectedPartSize(session, partNumber);
        if (contentLengthHeader >= 0L && contentLengthHeader != expectedPartSize) {
            throw new BusinessException(
                    ExtWorkflowResultCode.ATTACHMENT_UPLOAD_PART_INVALID,
                    "分片字节大小与预期不一致，预期: " + expectedPartSize
            );
        }

        StorageOperations storage = requireStorageOperations();
        ExactLengthWorkflowInputStream bounded = new ExactLengthWorkflowInputStream(bodyStream, expectedPartSize);
        try {
            if (totalParts == 1) {
                storage.upload(StorageUploadRequest.builder()
                        .path(session.getObjectKey())
                        .inputStream(bounded)
                        .contentType(session.getContentType())
                        .size(expectedPartSize)
                        .publicRead(false)
                        .overwrite(true)
                        .build());
            } else {
                storage.uploadChunk(session.getStorageUploadId(), partNumber, bounded, expectedPartSize);
            }
        } catch (RuntimeException ex) {
            BusinessException nested = findWorkflowBusinessException(ex);
            if (nested != null) {
                throw nested;
            }
            StorageException storageEx = findStorageException(ex);
            if (storageEx != null) {
                throw translateUploadProxyStorageException(storage, session, storageEx);
            }
            throw ex;
        }
        sessionStore.markPartUploaded(uploadToken, partNumber, tenantId, uploaderId);
    }

    /**
     * 完成审批附件上传：合片、核验真实落盘大小、读取前 8KB 执行魔数嗅探并落库 {@code DRAFT} 记录。
     *
     * @param tenantId    工作租户主键
     * @param uploaderId  上传人用户主键
     * @param uploadToken 上传会话令牌
     * @return 脱敏附件展示信息（不含对象键）
     */
    @Transactional(rollbackFor = Exception.class)
    public WorkflowAttachmentItem completeUpload(Long tenantId, Long uploaderId, String uploadToken) {
        if (tenantId == null || uploaderId == null || !StringUtils.hasText(uploadToken)) {
            throw new BusinessException(ExtWorkflowResultCode.ATTACHMENT_UPLOAD_INVALID, "附件完成参数不合法");
        }
        WorkflowAttachmentUploadSession session = sessionStore.tryAcquireComplete(uploadToken, tenantId, uploaderId);
        StorageOperations storage = requireStorageOperations();

        try {
            int totalParts = session.getTotalParts() != null ? session.getTotalParts() : 1;
            if (!WorkflowAttachmentSecurityGuard.MODE_PRESIGNED_SINGLE.equals(session.getUploadMode()) && totalParts > 1) {
                if (WorkflowAttachmentSecurityGuard.MODE_SERVER_PROXY.equals(session.getUploadMode())
                        && (session.getUploadedParts() == null || session.getUploadedParts().size() < totalParts)) {
                    throw new BusinessException(
                            ExtWorkflowResultCode.ATTACHMENT_UPLOAD_INVALID, "尚有代理分片未上传完成");
                }
                storage.completeChunkedUpload(session.getStorageUploadId(), session.getObjectKey(), totalParts);
            }

            StorageObject metadata = storage.getMetadata(session.getObjectKey());
            if (metadata == null || metadata.getSize() == null
                    || !Objects.equals(metadata.getSize(), session.getExpectedSize())) {
                throw new BusinessException(
                        ExtWorkflowResultCode.ATTACHMENT_UPLOAD_INVALID, "存储落盘实际字节大小与上传声明不一致");
            }

            int sniffLen = (int) Math.min(metadata.getSize(), WorkflowAttachmentSecurityGuard.HEADER_SNIFF_BYTES);
            byte[] headerBytes = readObjectHeaderRange(storage, session.getObjectKey(), sniffLen);
            String safeContentType = securityGuard.inspectHeaderBytes(
                    session.getFileName(), headerBytes, session.getContentType());

            LocalDateTime now = LocalDateTime.now(clock.withZone(WorkflowContextSupport.SHANGHAI_ZONE));
            ExtWfAttachment entity = new ExtWfAttachment();
            entity.setId(session.getAttachmentId());
            entity.setTenantId(tenantId);
            entity.setInstanceId(null);
            entity.setFieldKey(null);
            entity.setUploaderId(uploaderId);
            entity.setObjectKey(session.getObjectKey());
            entity.setFileName(session.getFileName());
            entity.setFileExt(session.getFileExt());
            entity.setContentType(safeContentType);
            entity.setFileSize(metadata.getSize());
            entity.setStatus(WorkflowAttachmentStatus.DRAFT.getCode());
            entity.setCreateTime(now);
            entity.setUpdateTime(now);
            attachmentMapper.insert(entity);

            sessionStore.delete(session.getUploadToken());
            return new WorkflowAttachmentItem(
                    entity.getId(),
                    entity.getFileName(),
                    entity.getFileSize(),
                    entity.getContentType()
            );
        } catch (RuntimeException ex) {
            cleanupFailedComplete(storage, session);
            if (ex instanceof BusinessException be) {
                throw be;
            }
            if (ex instanceof StorageException storageEx) {
                throw new BusinessException(ExtWorkflowResultCode.ATTACHMENT_STORAGE_ERROR, storageEx.getMsg(), storageEx);
            }
            throw ex;
        }
    }

    /**
     * 在流程发起、重提或审批提交同事务内原子核验并绑定所有提交表单中的附件（{@code DRAFT -> BOUND}），
     * 严防盗用他人草稿或跨实例嫁接已绑定附件（违反立即抛出 {@code 120015} 回滚事务）。
     *
     * @param tenantId             工作租户主键
     * @param operatorUserId       当前提交操作人用户主键
     * @param instanceId           目标流程实例主键
     * @param formSchema           流程版本表单 Schema 定义
     * @param nodeFieldPermissions 当前节点有效字段权限矩阵（可空）
     * @param submittedFormData    本次提交的表单数据
     */
    @Transactional(rollbackFor = Exception.class)
    public void bindDraftAttachments(
            Long tenantId,
            Long operatorUserId,
            Long instanceId,
            Map<String, Object> formSchema,
            Map<String, FieldPermission> nodeFieldPermissions,
            Map<String, Object> submittedFormData
    ) {
        if (tenantId == null || operatorUserId == null || instanceId == null
                || CollectionUtils.isEmpty(formSchema) || CollectionUtils.isEmpty(submittedFormData)) {
            return;
        }
        Set<String> uploadFieldKeys = WorkflowDefinitionValidator.extractFileUploadFieldKeys(formSchema);
        if (uploadFieldKeys.isEmpty()) {
            return;
        }

        Map<String, Set<Long>> fieldToFileIds = extractSubmittedAttachmentIds(
                uploadFieldKeys, nodeFieldPermissions, submittedFormData);
        if (fieldToFileIds.isEmpty()) {
            return;
        }

        Set<Long> allFileIds = new LinkedHashSet<>();
        fieldToFileIds.values().forEach(allFileIds::addAll);
        if (allFileIds.isEmpty()) {
            return;
        }

        // 一次批量查回台账，零 N+1
        List<ExtWfAttachment> records = attachmentMapper.selectList(
                Wrappers.<ExtWfAttachment>lambdaQuery()
                        .eq(ExtWfAttachment::getTenantId, tenantId)
                        .in(ExtWfAttachment::getId, allFileIds)
        );
        Map<Long, ExtWfAttachment> recordMap = new HashMap<>(allFileIds.size());
        if (!CollectionUtils.isEmpty(records)) {
            for (ExtWfAttachment record : records) {
                if (record != null && record.getId() != null) {
                    recordMap.put(record.getId(), record);
                }
            }
        }

        LocalDateTime now = LocalDateTime.now(clock.withZone(WorkflowContextSupport.SHANGHAI_ZONE));
        for (Map.Entry<String, Set<Long>> entry : fieldToFileIds.entrySet()) {
            String fieldKey = entry.getKey();
            for (Long fileId : entry.getValue()) {
                ExtWfAttachment existing = recordMap.get(fileId);
                if (existing == null || !Objects.equals(existing.getTenantId(), tenantId)) {
                    throw new BusinessException(
                            ExtWorkflowResultCode.ATTACHMENT_OWNERSHIP_DENIED,
                            "附件不存在或不属于当前工作租户: " + fileId
                    );
                }
                if (WorkflowAttachmentStatus.BOUND.getCode().equals(existing.getStatus())) {
                    if (!Objects.equals(existing.getInstanceId(), instanceId)
                            || !Objects.equals(existing.getFieldKey(), fieldKey)) {
                        throw new BusinessException(
                                ExtWorkflowResultCode.ATTACHMENT_OWNERSHIP_DENIED,
                                "禁止跨流程实例或跨字段盗链嫁接审批附件: " + fileId
                        );
                    }
                    continue;
                }
                if (!WorkflowAttachmentStatus.DRAFT.getCode().equals(existing.getStatus())
                        || !Objects.equals(existing.getUploaderId(), operatorUserId)) {
                    throw new BusinessException(
                            ExtWorkflowResultCode.ATTACHMENT_OWNERSHIP_DENIED,
                            "只能绑定本人上传的草稿态审批附件: " + fileId
                    );
                }
                int updated = attachmentMapper.bindDraftAttachment(
                        fileId, tenantId, operatorUserId, instanceId, fieldKey, now);
                if (updated != 1) {
                    throw new BusinessException(
                            ExtWorkflowResultCode.ATTACHMENT_OWNERSHIP_DENIED,
                            "审批附件绑定冲突，可能已被其他单据占用: " + fileId
                    );
                }
                existing.setStatus(WorkflowAttachmentStatus.BOUND.getCode());
                existing.setInstanceId(instanceId);
                existing.setFieldKey(fieldKey);
            }
        }
    }

    /**
     * 核验当前用户在实例内的访问权限及目标字段非 {@code HIDDEN} 约束后，现签受控下载短链（默认 5 分钟）。
     *
     * @param tenantId             工作租户主键
     * @param currentUserId        当前操作人用户主键
     * @param hasMonitorPermission 当前请求是否具备监控特权（{@code ext:workflow:monitor}）
     * @param fileId               附件主键
     * @return 现签下载短链响应结果
     */
    public WorkflowAttachmentDownloadResult createDownloadUrl(
            Long tenantId,
            Long currentUserId,
            boolean hasMonitorPermission,
            Long fileId
    ) {
        if (tenantId == null || currentUserId == null || fileId == null) {
            throw new BusinessException(ExtWorkflowResultCode.WORKFLOW_PARAM_INVALID, "下载附件参数不合法");
        }
        ExtWfAttachment attachment = attachmentMapper.selectOne(
                Wrappers.<ExtWfAttachment>lambdaQuery()
                        .eq(ExtWfAttachment::getTenantId, tenantId)
                        .eq(ExtWfAttachment::getId, fileId)
        );
        if (attachment == null) {
            throw new BusinessException(ExtWorkflowResultCode.ATTACHMENT_NOT_FOUND);
        }

        if (WorkflowAttachmentStatus.DRAFT.getCode().equals(attachment.getStatus())) {
            if (!Objects.equals(attachment.getUploaderId(), currentUserId)) {
                throw new BusinessException(
                        ExtWorkflowResultCode.ATTACHMENT_ACCESS_DENIED, "草稿态审批附件仅允许上传人本人下载");
            }
        } else {
            String tenantIdStr = String.valueOf(tenantId);
            ProcessInstance instance = attachment.getInstanceId() != null
                    ? instanceRepository.findById(tenantIdStr, attachment.getInstanceId())
                    : null;
            if (instance == null) {
                throw new BusinessException(ExtWorkflowResultCode.ATTACHMENT_NOT_FOUND, "附件关联流程实例不存在");
            }
            if (!hasMonitorPermission) {
                ProcessDefinitionVersion version = versionRepository.findByProcessKeyAndVersion(
                        tenantIdStr, instance.getProcessKey(), instance.getVersionNo());
                WorkflowParticipantView participation = accessGuard.resolveParticipation(
                        tenantIdStr, instance, version, currentUserId);
                if (!participation.isParticipant()) {
                    throw new BusinessException(
                            ExtWorkflowResultCode.ATTACHMENT_ACCESS_DENIED, "无权下载非本人参与流程实例的附件");
                }
                Map<String, FieldPermission> effectivePerms = formReadMasker.computePersonalEffectivePermissions(
                        version, participation);
                if (WorkflowFormReadMasker.isFieldHidden(effectivePerms, attachment.getFieldKey())) {
                    throw new BusinessException(
                            ExtWorkflowResultCode.ATTACHMENT_ACCESS_DENIED, "该附件所属表单字段对当前查看视角已隐藏");
                }
            }
        }

        StorageOperations storage = requireStorageOperations();
        Duration downloadTtl = properties.getAttachment().getDownloadUrlTtl();
        String safeFilename = WorkflowContextSupport.sanitizeDownloadFilename(
                attachment.getFileName(), attachment.getFileExt());
        try {
            PresignedUrl presigned = storage.getPresignedUrl(
                    PresignedDownloadRequest.builder()
                            .path(attachment.getObjectKey())
                            .duration(downloadTtl)
                            .downloadFilename(safeFilename)
                            .responseContentType(attachment.getContentType())
                            .responseContentDisposition(WorkflowContextSupport.buildAttachmentDisposition(safeFilename))
                            .build()
            );
            LocalDateTime expireAt = LocalDateTime.now(clock.withZone(WorkflowContextSupport.SHANGHAI_ZONE))
                    .plus(downloadTtl);
            return new WorkflowAttachmentDownloadResult(
                    attachment.getId(),
                    safeFilename,
                    attachment.getContentType(),
                    attachment.getFileSize(),
                    presigned.getUrl(),
                    expireAt
            );
        } catch (StorageException ex) {
            throw new BusinessException(ExtWorkflowResultCode.ATTACHMENT_STORAGE_ERROR, ex.getMsg(), ex);
        }
    }

    private Map<String, Set<Long>> extractSubmittedAttachmentIds(
            Set<String> uploadFieldKeys,
            Map<String, FieldPermission> nodeFieldPermissions,
            Map<String, Object> submittedFormData
    ) {
        Map<String, Set<Long>> result = new LinkedHashMap<>();
        for (String fullKey : uploadFieldKeys) {
            if (!CollectionUtils.isEmpty(nodeFieldPermissions)
                    && WorkflowFormReadMasker.isFieldHidden(nodeFieldPermissions, fullKey)) {
                // HIDDEN 字段不允许当前节点写入或覆盖（前序 applyAndValidate 已拦截）
                continue;
            }
            int dotIdx = fullKey.indexOf('.');
            if (dotIdx < 0) {
                Set<Long> ids = extractFileIdsFromValue(submittedFormData.get(fullKey));
                if (!ids.isEmpty()) {
                    result.put(fullKey, ids);
                }
            } else {
                String subformKey = fullKey.substring(0, dotIdx);
                String childKey = fullKey.substring(dotIdx + 1);
                Object containerVal = submittedFormData.get(subformKey);
                Set<Long> ids = new LinkedHashSet<>();
                if (containerVal instanceof Collection<?> rows) {
                    for (Object row : rows) {
                        if (row instanceof Map<?, ?> rowMap) {
                            ids.addAll(extractFileIdsFromValue(rowMap.get(childKey)));
                        }
                    }
                } else if (containerVal instanceof Map<?, ?> childMap) {
                    ids.addAll(extractFileIdsFromValue(childMap.get(childKey)));
                }
                if (!ids.isEmpty()) {
                    result.put(fullKey, ids);
                }
            }
        }
        return result;
    }

    private static Set<Long> extractFileIdsFromValue(Object val) {
        if (val == null) {
            return Collections.emptySet();
        }
        Set<Long> ids = new LinkedHashSet<>();
        if (val instanceof Collection<?> list) {
            for (Object item : list) {
                collectSingleFileId(item, ids);
            }
        } else {
            collectSingleFileId(val, ids);
        }
        return ids;
    }

    private static void collectSingleFileId(Object item, Set<Long> ids) {
        if (item == null) {
            return;
        }
        if (item instanceof Map<?, ?> map) {
            Object rawId = map.containsKey("fileId") ? map.get("fileId") : map.get("id");
            if (rawId != null) {
                Long parsed = WorkflowContextSupport.parsePositiveLong(String.valueOf(rawId));
                if (parsed == null) {
                    throw new BusinessException(
                            ExtWorkflowResultCode.ATTACHMENT_OWNERSHIP_DENIED, "附件列表包含非法 fileId 标识");
                }
                ids.add(parsed);
            }
            return;
        }
        Long parsed = WorkflowContextSupport.parsePositiveLong(String.valueOf(item));
        if (parsed != null) {
            ids.add(parsed);
        }
    }

    private String resolveEffectiveUploadMode(String storageType, long fileSize) {
        if (properties.getAttachment().getUploadMode() == WorkflowAttachmentUploadMode.SERVER_PROXY
                || "local".equalsIgnoreCase(storageType)) {
            return WorkflowAttachmentSecurityGuard.MODE_SERVER_PROXY;
        }
        long singleThreshold = properties.getAttachment().resolveEffectivePartSizeBytes(false);
        if (fileSize < singleThreshold) {
            return WorkflowAttachmentSecurityGuard.MODE_PRESIGNED_SINGLE;
        }
        return WorkflowAttachmentSecurityGuard.MODE_PRESIGNED_MULTIPART;
    }

    private List<WorkflowAttachmentInitResult.PartPresignedUrl> presignAllParts(
            StorageOperations storage,
            String objectKey,
            String storageUploadId,
            int totalParts,
            Duration duration
    ) {
        List<WorkflowAttachmentInitResult.PartPresignedUrl> partUrls = new ArrayList<>(totalParts);
        for (int partNumber = 1; partNumber <= totalParts; partNumber++) {
            PresignedUrl presigned = storage.getPresignedUploadPartUrl(
                    objectKey, storageUploadId, partNumber, duration);
            partUrls.add(new WorkflowAttachmentInitResult.PartPresignedUrl(
                    partNumber,
                    presigned.getUrl(),
                    WorkflowAttachmentSecurityGuard.sanitizePresignedHeaders(presigned.getHeaders())
            ));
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
                    ExtWorkflowResultCode.ATTACHMENT_STORAGE_ERROR, "读取审批附件文件头魔数区间失败", ex);
        }
    }

    private void cleanupFailedComplete(StorageOperations storage, WorkflowAttachmentUploadSession session) {
        if (storage != null) {
            abortChunkedQuietly(storage, session.getStorageUploadId());
            deleteObjectQuietly(storage, session.getObjectKey());
        }
        try {
            sessionStore.delete(session.getUploadToken());
        } catch (RuntimeException cleanupEx) {
            log.warn("附件上传完成失败后清理会话异常: uploadToken={}", session.getUploadToken(), cleanupEx);
        }
    }

    private static void abortChunkedQuietly(StorageOperations storage, String storageUploadId) {
        if (!StringUtils.hasText(storageUploadId)) {
            return;
        }
        try {
            storage.abortChunkedUpload(storageUploadId);
        } catch (RuntimeException ex) {
            log.warn("中止审批附件分片上传异常（已忽略）: storageUploadId={}", storageUploadId, ex);
        }
    }

    private static void deleteObjectQuietly(StorageOperations storage, String objectKey) {
        if (!StringUtils.hasText(objectKey)) {
            return;
        }
        try {
            storage.delete(objectKey);
        } catch (RuntimeException ex) {
            log.warn("清理审批附件存储对象异常（已忽略）: objectKey={}", objectKey, ex);
        }
    }

    private StorageOperations requireStorageOperations() {
        StorageOperations storage = storageOperationsProvider != null ? storageOperationsProvider.getIfAvailable() : null;
        if (storage == null) {
            throw new BusinessException(ExtWorkflowResultCode.ATTACHMENT_STORAGE_ERROR, "对象存储服务未启用");
        }
        return storage;
    }

    private String resolveStorageType() {
        StorageProperties props = storagePropertiesProvider != null ? storagePropertiesProvider.getIfAvailable() : null;
        return props != null && StringUtils.hasText(props.getType()) ? props.getType().trim().toLowerCase() : "s3";
    }

    private static int calculateTotalParts(long fileSize, long partSizeBytes) {
        return (int) ((fileSize + partSizeBytes - 1L) / partSizeBytes);
    }

    private static long computeExpectedPartSize(WorkflowAttachmentUploadSession session, int partNumber) {
        int totalParts = session.getTotalParts();
        long partSize = session.getPartSize();
        if (partNumber < totalParts) {
            return partSize;
        }
        return session.getExpectedSize() - partSize * (totalParts - 1L);
    }

    private BusinessException translateUploadProxyStorageException(
            StorageOperations storage,
            WorkflowAttachmentUploadSession session,
            StorageException storageEx
    ) {
        Integer code = storageEx.getCode();
        if (Objects.equals(code, StorageResultCode.STORAGE_FILE_TYPE_MISMATCH.getCode())
                || Objects.equals(code, StorageResultCode.STORAGE_FILE_NOT_ALLOWED.getCode())
                || Objects.equals(code, StorageResultCode.STORAGE_SIZE_EXCEEDED.getCode())) {
            cleanupFailedComplete(storage, session);
            return new BusinessException(ExtWorkflowResultCode.ATTACHMENT_UPLOAD_INVALID, storageEx.getMsg(), storageEx);
        }
        return new BusinessException(ExtWorkflowResultCode.ATTACHMENT_STORAGE_ERROR, storageEx.getMsg(), storageEx);
    }

    private static BusinessException findWorkflowBusinessException(Throwable throwable) {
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
}
