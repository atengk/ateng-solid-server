package io.github.atengk.solid.ext.ai.session;

import io.github.atengk.boot.core.exception.BusinessException;
import io.github.atengk.solid.ext.ai.enums.ExtAiResultCode;
import org.springframework.util.StringUtils;

import java.time.Duration;
import java.util.LinkedHashSet;
import java.util.Objects;
import java.util.concurrent.ConcurrentHashMap;

/**
 * 内存态知识库上传会话存储兜底实现（仅用于未装配 Redis 的开发或纯单测环境）。
 *
 * @author Ateng
 * @since 2026-12-17
 */
public class InMemoryAiUploadSessionStore implements AiUploadSessionStore {

    private final ConcurrentHashMap<String, AiUploadSession> sessions = new ConcurrentHashMap<>();

    @Override
    public void create(AiUploadSession session, Duration ttl) {
        if (session == null || !StringUtils.hasText(session.getUploadToken())) {
            throw new IllegalArgumentException("上传会话与令牌不能为空");
        }
        long now = System.currentTimeMillis();
        long ttlMs = ttl != null ? Math.max(1L, ttl.toMillis()) : Duration.ofHours(2).toMillis();
        session.setCreatedAtEpochMs(now);
        session.setExpireAtEpochMs(now + ttlMs);
        session.setStatus(AiUploadSessionStatus.INIT);
        if (session.getUploadedParts() == null) {
            session.setUploadedParts(new LinkedHashSet<>());
        }
        sessions.put(session.getUploadToken().trim(), copyOf(session));
    }

    @Override
    public AiUploadSession get(String uploadToken) {
        if (!StringUtils.hasText(uploadToken)) {
            return null;
        }
        String key = uploadToken.trim();
        AiUploadSession session = sessions.get(key);
        if (session == null || isExpired(session)) {
            if (session != null) {
                sessions.remove(key);
            }
            return null;
        }
        return copyOf(session);
    }

    @Override
    public void markPartUploaded(String uploadToken, int partNumber, long tenantId, long kbId, long userId) {
        sessions.compute(normalizeToken(uploadToken), (key, current) -> {
            if (current == null || isExpired(current)
                    || !Objects.equals(current.getTenantId(), tenantId)
                    || !Objects.equals(current.getKbId(), kbId)
                    || !Objects.equals(current.getOperatorUserId(), userId)) {
                throw new BusinessException(ExtAiResultCode.AI_KB_UPLOAD_SESSION_INVALID);
            }
            if (current.getStatus() != AiUploadSessionStatus.INIT) {
                throw new BusinessException(ExtAiResultCode.AI_KB_UPLOAD_SESSION_INVALID, "上传会话状态不允许继续写入分片");
            }
            current.getUploadedParts().add(partNumber);
            return current;
        });
    }

    @Override
    public AiUploadSession tryAcquireConsume(String uploadToken, long tenantId, long kbId, long userId) {
        AiUploadSession consumed = sessions.compute(normalizeToken(uploadToken), (key, current) -> {
            if (current == null || isExpired(current)
                    || !Objects.equals(current.getTenantId(), tenantId)
                    || !Objects.equals(current.getKbId(), kbId)
                    || !Objects.equals(current.getOperatorUserId(), userId)) {
                throw new BusinessException(ExtAiResultCode.AI_KB_UPLOAD_SESSION_INVALID);
            }
            if (current.getStatus() != AiUploadSessionStatus.INIT) {
                throw new BusinessException(ExtAiResultCode.AI_KB_UPLOAD_SESSION_INVALID, "上传会话已被消费或已失效");
            }
            current.setStatus(AiUploadSessionStatus.CONSUMING);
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

    private static boolean isExpired(AiUploadSession session) {
        return session.getExpireAtEpochMs() > 0L && System.currentTimeMillis() > session.getExpireAtEpochMs();
    }

    private static String normalizeToken(String uploadToken) {
        if (!StringUtils.hasText(uploadToken)) {
            throw new BusinessException(ExtAiResultCode.AI_KB_UPLOAD_SESSION_INVALID);
        }
        return uploadToken.trim();
    }

    private static AiUploadSession copyOf(AiUploadSession src) {
        return AiUploadSession.builder()
                .uploadToken(src.getUploadToken())
                .tenantId(src.getTenantId())
                .kbId(src.getKbId())
                .operatorUserId(src.getOperatorUserId())
                .originalFilename(src.getOriginalFilename())
                .formatCode(src.getFormatCode())
                .tmpObjectKey(src.getTmpObjectKey())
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
                .createdAtEpochMs(src.getCreatedAtEpochMs())
                .expireAtEpochMs(src.getExpireAtEpochMs())
                .build();
    }
}
