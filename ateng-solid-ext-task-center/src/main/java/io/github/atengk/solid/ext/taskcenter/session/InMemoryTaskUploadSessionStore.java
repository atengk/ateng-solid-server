package io.github.atengk.solid.ext.taskcenter.session;

import io.github.atengk.boot.core.exception.BusinessException;
import io.github.atengk.solid.ext.taskcenter.enums.ExtTaskCenterResultCode;

import java.time.Duration;
import java.util.Iterator;
import java.util.LinkedHashSet;
import java.util.Map;
import java.util.Objects;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.locks.ReentrantLock;

/**
 * 内存有界上传会话存储实现（仅用于未装配 Redis 或显式关闭 Redis 的单机/离线测试环境）。
 *
 * @author Ateng
 * @since 2026-12-15
 */
public class InMemoryTaskUploadSessionStore implements TaskUploadSessionStore {

    private static final int DEFAULT_MAX_CAPACITY = 10_000;

    private final ConcurrentHashMap<String, SessionHolder> sessions = new ConcurrentHashMap<>();
    private final int maxCapacity;

    /**
     * 使用默认最大容量（10,000）构造内存上传会话存储。
     */
    public InMemoryTaskUploadSessionStore() {
        this(DEFAULT_MAX_CAPACITY);
    }

    /**
     * 使用指定最大容量构造内存上传会话存储。
     *
     * @param maxCapacity 最大会话容量
     */
    public InMemoryTaskUploadSessionStore(int maxCapacity) {
        this.maxCapacity = Math.max(1, maxCapacity);
    }

    @Override
    public void create(TaskUploadSession session, Duration ttl) {
        if (session == null || session.getUploadToken() == null) {
            throw new IllegalArgumentException("上传会话与令牌不能为空");
        }
        long now = System.currentTimeMillis();
        long expireAt = now + Math.max(1L, ttl.toMillis());
        evictExpiredAndOverflow(now);
        session.setCreatedAtEpochMs(now);
        session.setExpireAtEpochMs(expireAt);
        session.setStatus(TaskUploadSessionStatus.INIT);
        TaskUploadSession copy = copySession(session);
        sessions.put(copy.getUploadToken(), new SessionHolder(copy));
    }

    @Override
    public TaskUploadSession get(String uploadToken) {
        if (uploadToken == null) {
            return null;
        }
        SessionHolder holder = sessions.get(uploadToken);
        if (holder == null) {
            return null;
        }
        holder.lock.lock();
        try {
            if (isExpired(holder.session, System.currentTimeMillis())) {
                sessions.remove(uploadToken, holder);
                return null;
            }
            return copySession(holder.session);
        } finally {
            holder.lock.unlock();
        }
    }

    @Override
    public void markPartUploaded(String uploadToken, int partNumber, long tenantId, long userId) {
        SessionHolder holder = requireHolder(uploadToken);
        holder.lock.lock();
        try {
            assertValidOwnerAndInit(holder, uploadToken, tenantId, userId, null);
            if (holder.session.getUploadedParts() == null) {
                holder.session.setUploadedParts(new LinkedHashSet<>());
            }
            holder.session.getUploadedParts().add(partNumber);
        } finally {
            holder.lock.unlock();
        }
    }

    @Override
    public TaskUploadSession tryAcquireConsume(String uploadToken, long tenantId, long userId, String taskCode) {
        SessionHolder holder = requireHolder(uploadToken);
        holder.lock.lock();
        try {
            assertValidOwnerAndInit(holder, uploadToken, tenantId, userId, taskCode);
            holder.session.setStatus(TaskUploadSessionStatus.CONSUMING);
            return copySession(holder.session);
        } finally {
            holder.lock.unlock();
        }
    }

    @Override
    public TaskUploadSession tryAcquireAbort(String uploadToken, long tenantId, long userId) {
        if (uploadToken == null) {
            return null;
        }
        SessionHolder holder = sessions.get(uploadToken);
        if (holder == null) {
            return null;
        }
        holder.lock.lock();
        try {
            if (isExpired(holder.session, System.currentTimeMillis())) {
                sessions.remove(uploadToken, holder);
                return null;
            }
            if (!Objects.equals(holder.session.getTenantId(), tenantId)
                    || !Objects.equals(holder.session.getOperatorUserId(), userId)) {
                throw new BusinessException(ExtTaskCenterResultCode.TASK_UPLOAD_SESSION_NOT_FOUND);
            }
            if (holder.session.getStatus() == TaskUploadSessionStatus.ABORTED) {
                return null;
            }
            if (holder.session.getStatus() != TaskUploadSessionStatus.INIT) {
                throw new BusinessException(ExtTaskCenterResultCode.TASK_UPLOAD_SESSION_CONFLICT);
            }
            holder.session.setStatus(TaskUploadSessionStatus.ABORTED);
            return copySession(holder.session);
        } finally {
            holder.lock.unlock();
        }
    }

    @Override
    public void delete(String uploadToken) {
        if (uploadToken != null) {
            sessions.remove(uploadToken);
        }
    }

    private SessionHolder requireHolder(String uploadToken) {
        if (uploadToken == null) {
            throw new BusinessException(ExtTaskCenterResultCode.TASK_UPLOAD_SESSION_NOT_FOUND);
        }
        SessionHolder holder = sessions.get(uploadToken);
        if (holder == null) {
            throw new BusinessException(ExtTaskCenterResultCode.TASK_UPLOAD_SESSION_NOT_FOUND);
        }
        return holder;
    }

    private void assertValidOwnerAndInit(
            SessionHolder holder,
            String uploadToken,
            long tenantId,
            long userId,
            String expectedTaskCode
    ) {
        TaskUploadSession existing = holder.session;
        if (isExpired(existing, System.currentTimeMillis())) {
            sessions.remove(uploadToken, holder);
            throw new BusinessException(ExtTaskCenterResultCode.TASK_UPLOAD_SESSION_NOT_FOUND);
        }
        boolean taskMatched = expectedTaskCode == null || Objects.equals(existing.getTaskCode(), expectedTaskCode);
        if (!Objects.equals(existing.getTenantId(), tenantId)
                || !Objects.equals(existing.getOperatorUserId(), userId)
                || !taskMatched) {
            throw new BusinessException(ExtTaskCenterResultCode.TASK_UPLOAD_SESSION_NOT_FOUND);
        }
        if (existing.getStatus() != TaskUploadSessionStatus.INIT) {
            throw new BusinessException(ExtTaskCenterResultCode.TASK_UPLOAD_SESSION_CONFLICT);
        }
    }

    private void evictExpiredAndOverflow(long now) {
        Iterator<Map.Entry<String, SessionHolder>> iterator = sessions.entrySet().iterator();
        while (iterator.hasNext()) {
            Map.Entry<String, SessionHolder> entry = iterator.next();
            if (isExpired(entry.getValue().session, now)) {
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

    private static boolean isExpired(TaskUploadSession session, long now) {
        return session.getExpireAtEpochMs() != null && session.getExpireAtEpochMs() < now;
    }

    private static TaskUploadSession copySession(TaskUploadSession src) {
        return TaskUploadSession.builder()
                .uploadToken(src.getUploadToken())
                .tenantId(src.getTenantId())
                .operatorUserId(src.getOperatorUserId())
                .operatorUsername(src.getOperatorUsername())
                .taskCode(src.getTaskCode())
                .originalName(src.getOriginalName())
                .objectKey(src.getObjectKey())
                .storageType(src.getStorageType())
                .fileExt(src.getFileExt())
                .contentType(src.getContentType())
                .declaredSize(src.getDeclaredSize())
                .uploadMode(src.getUploadMode())
                .partSize(src.getPartSize())
                .totalParts(src.getTotalParts())
                .multipartUploadId(src.getMultipartUploadId())
                .status(src.getStatus())
                .uploadedParts(src.getUploadedParts() != null
                        ? new LinkedHashSet<>(src.getUploadedParts())
                        : new LinkedHashSet<>())
                .createdAtEpochMs(src.getCreatedAtEpochMs())
                .expireAtEpochMs(src.getExpireAtEpochMs())
                .build();
    }

    private static final class SessionHolder {
        private final ReentrantLock lock = new ReentrantLock();
        private final TaskUploadSession session;

        private SessionHolder(TaskUploadSession session) {
            this.session = session;
        }
    }
}
