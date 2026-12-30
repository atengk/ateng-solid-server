package io.github.atengk.solid.ext.file.session;

import io.github.atengk.boot.core.exception.BusinessException;
import io.github.atengk.solid.ext.file.enums.ExtFileResultCode;

import java.time.Duration;
import java.util.Iterator;
import java.util.LinkedHashSet;
import java.util.Map;
import java.util.Objects;
import java.util.concurrent.ConcurrentHashMap;

/**
 * 内存有界上传会话存储实现（仅用于显式关闭或未装配 Redis 的离线/单机测试环境）。
 *
 * @author Ateng
 * @since 2026-12-04
 */
public class InMemoryFileUploadSessionStore implements FileUploadSessionStore {

    private static final int DEFAULT_MAX_CAPACITY = 10_000;

    private final ConcurrentHashMap<String, FileUploadSession> sessions = new ConcurrentHashMap<>();
    private final int maxCapacity;

    /**
     * 使用默认最大容量（10,000）构造内存会话存储。
     */
    public InMemoryFileUploadSessionStore() {
        this(DEFAULT_MAX_CAPACITY);
    }

    /**
     * 使用指定最大容量构造内存会话存储。
     *
     * @param maxCapacity 最大会话容量
     */
    public InMemoryFileUploadSessionStore(int maxCapacity) {
        this.maxCapacity = Math.max(1, maxCapacity);
    }

    @Override
    public void create(FileUploadSession session, Duration ttl) {
        if (session == null || session.getUploadToken() == null) {
            throw new IllegalArgumentException("上传会话与令牌不能为空");
        }
        long now = System.currentTimeMillis();
        long expireAt = now + Math.max(1L, ttl.toMillis());
        evictExpiredAndOverflow(now);
        session.setCreatedAtEpochMs(now);
        session.setExpireAtEpochMs(expireAt);
        session.setStatus(FileUploadSessionStatus.UPLOADING);
        FileUploadSession copy = copySession(session);
        sessions.put(copy.getUploadToken(), copy);
    }

    @Override
    public FileUploadSession get(String uploadToken) {
        if (uploadToken == null) {
            return null;
        }
        FileUploadSession existing = sessions.get(uploadToken);
        if (existing == null) {
            return null;
        }
        synchronized (existing) {
            if (isExpired(existing, System.currentTimeMillis())) {
                sessions.remove(uploadToken, existing);
                return null;
            }
            return copySession(existing);
        }
    }

    @Override
    public void markPartUploaded(String uploadToken, int partNumber, long tenantId, long userId) {
        FileUploadSession existing = requireActiveSession(uploadToken);
        synchronized (existing) {
            assertValidOwnerAndUploading(existing, tenantId, userId, uploadToken);
            if (existing.getUploadedParts() == null) {
                existing.setUploadedParts(new LinkedHashSet<>());
            }
            existing.getUploadedParts().add(partNumber);
        }
    }

    @Override
    public FileUploadSession tryAcquireConfirm(String uploadToken, long tenantId, long userId) {
        FileUploadSession existing = requireActiveSession(uploadToken);
        synchronized (existing) {
            assertValidOwnerAndUploading(existing, tenantId, userId, uploadToken);
            existing.setStatus(FileUploadSessionStatus.CONFIRMING);
            return copySession(existing);
        }
    }

    @Override
    public FileUploadSession tryAcquireAbort(String uploadToken, long tenantId, long userId) {
        FileUploadSession existing = requireActiveSession(uploadToken);
        synchronized (existing) {
            assertValidOwnerAndUploading(existing, tenantId, userId, uploadToken);
            existing.setStatus(FileUploadSessionStatus.ABORTED);
            return copySession(existing);
        }
    }

    @Override
    public void markCompleted(String uploadToken) {
        if (uploadToken != null) {
            sessions.remove(uploadToken);
        }
    }

    @Override
    public void delete(String uploadToken) {
        if (uploadToken != null) {
            sessions.remove(uploadToken);
        }
    }

    private FileUploadSession requireActiveSession(String uploadToken) {
        if (uploadToken == null) {
            throw new BusinessException(ExtFileResultCode.UPLOAD_SESSION_INVALID);
        }
        FileUploadSession existing = sessions.get(uploadToken);
        if (existing == null) {
            throw new BusinessException(ExtFileResultCode.UPLOAD_SESSION_INVALID);
        }
        return existing;
    }

    private void assertValidOwnerAndUploading(
            FileUploadSession existing,
            long tenantId,
            long userId,
            String uploadToken
    ) {
        if (isExpired(existing, System.currentTimeMillis())) {
            sessions.remove(uploadToken, existing);
            throw new BusinessException(ExtFileResultCode.UPLOAD_SESSION_INVALID);
        }
        if (!Objects.equals(existing.getTenantId(), tenantId)
                || !Objects.equals(existing.getUserId(), userId)
                || existing.getStatus() != FileUploadSessionStatus.UPLOADING) {
            throw new BusinessException(ExtFileResultCode.UPLOAD_SESSION_INVALID);
        }
    }

    private void evictExpiredAndOverflow(long now) {
        Iterator<Map.Entry<String, FileUploadSession>> iterator = sessions.entrySet().iterator();
        while (iterator.hasNext()) {
            Map.Entry<String, FileUploadSession> entry = iterator.next();
            if (isExpired(entry.getValue(), now)) {
                iterator.remove();
            }
        }
        if (sessions.size() >= maxCapacity) {
            Iterator<String> keyIterator = sessions.keySet().iterator();
            while (sessions.size() >= maxCapacity && keyIterator.hasNext()) {
                keyIterator.next();
                keyIterator.remove();
            }
        }
    }

    private static boolean isExpired(FileUploadSession session, long now) {
        return session.getExpireAtEpochMs() != null && session.getExpireAtEpochMs() < now;
    }

    private static FileUploadSession copySession(FileUploadSession src) {
        return FileUploadSession.builder()
                .uploadToken(src.getUploadToken())
                .tenantId(src.getTenantId())
                .userId(src.getUserId())
                .userName(src.getUserName())
                .originalName(src.getOriginalName())
                .objectKey(src.getObjectKey())
                .storageType(src.getStorageType())
                .fileExt(src.getFileExt())
                .fileCategory(src.getFileCategory())
                .contentType(src.getContentType())
                .fileSize(src.getFileSize())
                .accessLevel(src.getAccessLevel())
                .uploadMode(src.getUploadMode())
                .partSize(src.getPartSize())
                .totalParts(src.getTotalParts())
                .chunkUploadId(src.getChunkUploadId())
                .bizType(src.getBizType())
                .bizId(src.getBizId())
                .remark(src.getRemark())
                .bizScope(src.getBizScope())
                .declaredSha256(src.getDeclaredSha256())
                .status(src.getStatus())
                .uploadedParts(src.getUploadedParts() != null
                        ? new LinkedHashSet<>(src.getUploadedParts())
                        : new LinkedHashSet<>())
                .createdAtEpochMs(src.getCreatedAtEpochMs())
                .expireAtEpochMs(src.getExpireAtEpochMs())
                .build();
    }
}
