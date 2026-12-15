package io.github.atengk.solid.ext.workflow.attachment;

import io.github.atengk.boot.core.exception.BusinessException;
import io.github.atengk.solid.ext.workflow.api.result.ExtWorkflowResultCode;
import org.springframework.util.StringUtils;

import java.time.Duration;
import java.util.LinkedHashSet;
import java.util.Objects;
import java.util.concurrent.ConcurrentHashMap;

/**
 * 基于 JVM 有界内存的审批附件上传会话存储（仅在未开启 Redis 的单机或离线测试环境使用）。
 *
 * @author Ateng
 * @since 2026-12-15
 */
public class InMemoryWorkflowAttachmentUploadSessionStore implements WorkflowAttachmentUploadSessionStore {

    private static final int MAX_ENTRIES = 10_000;

    private final ConcurrentHashMap<String, WorkflowAttachmentUploadSession> sessions = new ConcurrentHashMap<>();

    @Override
    public void create(WorkflowAttachmentUploadSession session, Duration ttl) {
        if (session == null || !StringUtils.hasText(session.getUploadToken())) {
            throw new IllegalArgumentException("上传会话与令牌不能为空");
        }
        evictExpired();
        if (sessions.size() >= MAX_ENTRIES) {
            throw new BusinessException(ExtWorkflowResultCode.UPLOAD_SESSION_UNAVAILABLE, "本地上传会话队列已满，请稍后再试");
        }
        long now = System.currentTimeMillis();
        long ttlMs = Math.max(1L, ttl.toMillis());
        session.setCreatedAtEpochMs(now);
        session.setExpireAtEpochMs(now + ttlMs);
        session.setStatus("INIT");
        if (session.getUploadedParts() == null) {
            session.setUploadedParts(new LinkedHashSet<>());
        }
        sessions.put(session.getUploadToken(), copySession(session));
    }

    @Override
    public WorkflowAttachmentUploadSession get(String uploadToken) {
        if (!StringUtils.hasText(uploadToken)) {
            return null;
        }
        WorkflowAttachmentUploadSession session = sessions.get(uploadToken);
        if (session == null) {
            return null;
        }
        if (session.getExpireAtEpochMs() < System.currentTimeMillis()) {
            sessions.remove(uploadToken, session);
            return null;
        }
        return copySession(session);
    }

    @Override
    public void markPartUploaded(String uploadToken, int partNumber, long tenantId, long uploaderId) {
        WorkflowAttachmentUploadSession session = sessions.get(uploadToken);
        if (session == null
                || session.getExpireAtEpochMs() < System.currentTimeMillis()
                || !Objects.equals(session.getTenantId(), tenantId)
                || !Objects.equals(session.getUploaderId(), uploaderId)) {
            throw new BusinessException(ExtWorkflowResultCode.ATTACHMENT_UPLOAD_INVALID, "上传会话不存在或已过期");
        }
        synchronized (session) {
            if (!"INIT".equals(session.getStatus())) {
                throw new BusinessException(ExtWorkflowResultCode.ATTACHMENT_UPLOAD_INVALID, "上传会话状态不允许继续写入分片");
            }
            if (session.getUploadedParts() == null) {
                session.setUploadedParts(new LinkedHashSet<>());
            }
            session.getUploadedParts().add(partNumber);
        }
    }

    @Override
    public WorkflowAttachmentUploadSession tryAcquireComplete(String uploadToken, long tenantId, long uploaderId) {
        WorkflowAttachmentUploadSession session = sessions.get(uploadToken);
        if (session == null
                || session.getExpireAtEpochMs() < System.currentTimeMillis()
                || !Objects.equals(session.getTenantId(), tenantId)
                || !Objects.equals(session.getUploaderId(), uploaderId)) {
            throw new BusinessException(ExtWorkflowResultCode.ATTACHMENT_UPLOAD_INVALID, "上传会话不存在、无权访问或已过期");
        }
        synchronized (session) {
            if (!"INIT".equals(session.getStatus())) {
                throw new BusinessException(ExtWorkflowResultCode.ATTACHMENT_UPLOAD_INVALID, "上传会话已被消费或正在处理");
            }
            session.setStatus("COMPLETING");
            return copySession(session);
        }
    }

    @Override
    public void delete(String uploadToken) {
        if (StringUtils.hasText(uploadToken)) {
            sessions.remove(uploadToken);
        }
    }

    private void evictExpired() {
        long now = System.currentTimeMillis();
        sessions.entrySet().removeIf(entry -> entry.getValue().getExpireAtEpochMs() < now);
    }

    private static WorkflowAttachmentUploadSession copySession(WorkflowAttachmentUploadSession src) {
        return WorkflowAttachmentUploadSession.builder()
                .uploadToken(src.getUploadToken())
                .tenantId(src.getTenantId())
                .uploaderId(src.getUploaderId())
                .attachmentId(src.getAttachmentId())
                .objectKey(src.getObjectKey())
                .fileName(src.getFileName())
                .fileExt(src.getFileExt())
                .contentType(src.getContentType())
                .expectedSize(src.getExpectedSize())
                .partSize(src.getPartSize())
                .totalParts(src.getTotalParts())
                .uploadMode(src.getUploadMode())
                .storageUploadId(src.getStorageUploadId())
                .uploadedParts(src.getUploadedParts() != null
                        ? new LinkedHashSet<>(src.getUploadedParts())
                        : new LinkedHashSet<>())
                .status(src.getStatus())
                .createdAtEpochMs(src.getCreatedAtEpochMs())
                .expireAtEpochMs(src.getExpireAtEpochMs())
                .build();
    }
}
