package io.github.atengk.solid.ext.document.session;

import io.github.atengk.boot.core.exception.BusinessException;
import io.github.atengk.solid.ext.document.enums.ExtDocumentResultCode;
import org.springframework.util.StringUtils;

import java.time.Duration;
import java.util.LinkedHashSet;
import java.util.Objects;
import java.util.concurrent.ConcurrentHashMap;

/**
 * 内存态大 PDF 上传会话存储兜底实现（仅用于未配置 Redis 的开发/离线单测环境，生产强校验 Redis 必须就绪）。
 *
 * @author Ateng
 * @since 2026-12-17
 */
public class InMemoryDocUploadSessionStore implements DocUploadSessionStore {

    private final ConcurrentHashMap<String, DocUploadSession> sessions = new ConcurrentHashMap<>();

    @Override
    public void create(DocUploadSession session, Duration ttl) {
        if (session == null || !StringUtils.hasText(session.getUploadToken())) {
            throw new IllegalArgumentException("上传会话与令牌不能为空");
        }
        long now = System.currentTimeMillis();
        long ttlMs = ttl != null ? Math.max(1L, ttl.toMillis()) : Duration.ofHours(24).toMillis();
        session.setCreatedAtEpochMs(now);
        session.setExpireAtEpochMs(now + ttlMs);
        session.setStatus(DocUploadSessionStatus.INIT);
        if (session.getUploadedParts() == null) {
            session.setUploadedParts(new LinkedHashSet<>());
        }
        sessions.put(session.getUploadToken(), copyOf(session));
    }

    @Override
    public DocUploadSession get(String uploadToken) {
        if (!StringUtils.hasText(uploadToken)) {
            return null;
        }
        DocUploadSession session = sessions.get(uploadToken.trim());
        if (session == null || isExpired(session)) {
            if (session != null) {
                sessions.remove(uploadToken.trim());
            }
            return null;
        }
        return copyOf(session);
    }

    @Override
    public void markPartUploaded(String uploadToken, int partNumber, long tenantId, long userId) {
        sessions.compute(normalizeToken(uploadToken), (key, current) -> {
            if (current == null || isExpired(current)
                    || !Objects.equals(current.getTenantId(), tenantId)
                    || !Objects.equals(current.getOperatorUserId(), userId)) {
                throw new BusinessException(ExtDocumentResultCode.DOC_UPLOAD_SESSION_INVALID);
            }
            if (current.getStatus() != DocUploadSessionStatus.INIT) {
                throw new BusinessException(ExtDocumentResultCode.DOC_UPLOAD_SESSION_INVALID, "上传会话状态不允许继续写入分片");
            }
            current.getUploadedParts().add(partNumber);
            return current;
        });
    }

    @Override
    public DocUploadSession markReady(
            String uploadToken,
            long tenantId,
            long userId,
            long verifiedFileSize,
            String verifiedSha256,
            int verifiedPageCount
    ) {
        DocUploadSession updated = sessions.compute(normalizeToken(uploadToken), (key, current) -> {
            if (current == null || isExpired(current)
                    || !Objects.equals(current.getTenantId(), tenantId)
                    || !Objects.equals(current.getOperatorUserId(), userId)) {
                throw new BusinessException(ExtDocumentResultCode.DOC_UPLOAD_SESSION_INVALID);
            }
            if (current.getStatus() == DocUploadSessionStatus.CONSUMING) {
                throw new BusinessException(ExtDocumentResultCode.DOC_UPLOAD_SESSION_INVALID, "上传会话已被消费");
            }
            current.setStatus(DocUploadSessionStatus.READY);
            current.setVerifiedFileSize(verifiedFileSize);
            current.setVerifiedSha256(verifiedSha256);
            current.setVerifiedPageCount(verifiedPageCount);
            return current;
        });
        return copyOf(updated);
    }

    @Override
    public DocUploadSession tryAcquireConsume(String uploadToken, long tenantId, long userId) {
        DocUploadSession consumed = sessions.compute(normalizeToken(uploadToken), (key, current) -> {
            if (current == null || isExpired(current)
                    || !Objects.equals(current.getTenantId(), tenantId)
                    || !Objects.equals(current.getOperatorUserId(), userId)) {
                throw new BusinessException(ExtDocumentResultCode.DOC_UPLOAD_SESSION_INVALID);
            }
            if (current.getStatus() == DocUploadSessionStatus.CONSUMING) {
                throw new BusinessException(ExtDocumentResultCode.DOC_UPLOAD_SESSION_INVALID, "上传会话已被消费，请重新上传");
            }
            current.setStatus(DocUploadSessionStatus.CONSUMING);
            return current;
        });
        return copyOf(consumed);
    }

    @Override
    public void delete(String uploadToken) {
        if (StringUtils.hasText(uploadToken)) {
            sessions.remove(uploadToken.trim());
        }
    }

    private static boolean isExpired(DocUploadSession session) {
        return session.getExpireAtEpochMs() > 0L && System.currentTimeMillis() > session.getExpireAtEpochMs();
    }

    private static String normalizeToken(String uploadToken) {
        if (!StringUtils.hasText(uploadToken)) {
            throw new BusinessException(ExtDocumentResultCode.DOC_UPLOAD_SESSION_INVALID);
        }
        return uploadToken.trim();
    }

    private static DocUploadSession copyOf(DocUploadSession src) {
        return DocUploadSession.builder()
                .uploadToken(src.getUploadToken())
                .tenantId(src.getTenantId())
                .operatorUserId(src.getOperatorUserId())
                .originalFilename(src.getOriginalFilename())
                .objectKey(src.getObjectKey())
                .storageType(src.getStorageType())
                .uploadMode(src.getUploadMode())
                .declaredSize(src.getDeclaredSize())
                .partSize(src.getPartSize())
                .totalParts(src.getTotalParts())
                .multipartUploadId(src.getMultipartUploadId())
                .uploadedParts(src.getUploadedParts() != null
                        ? new LinkedHashSet<>(src.getUploadedParts())
                        : new LinkedHashSet<>())
                .status(src.getStatus())
                .verifiedFileSize(src.getVerifiedFileSize())
                .verifiedSha256(src.getVerifiedSha256())
                .verifiedPageCount(src.getVerifiedPageCount())
                .createdAtEpochMs(src.getCreatedAtEpochMs())
                .expireAtEpochMs(src.getExpireAtEpochMs())
                .build();
    }
}
