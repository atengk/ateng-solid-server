package io.github.atengk.solid.ext.file.session;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.github.atengk.boot.core.exception.BusinessException;
import io.github.atengk.solid.ext.file.enums.ExtFileResultCode;
import org.springframework.dao.DataAccessException;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.script.DefaultRedisScript;
import org.springframework.util.StringUtils;

import java.time.Duration;
import java.util.Collections;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

/**
 * 基于 Redis Hash 与原子 Lua 脚本的高可用分布式上传会话存储（Redis 启用时异常严格 Fail-Closed 抛出 {@code 110008}）。
 *
 * @author Ateng
 * @since 2026-12-04
 */
public class RedisFileUploadSessionStore implements FileUploadSessionStore {

    private static final String KEY_PREFIX = "solid:ext:file:upload-session:";
    private static final String STATUS_UPLOADING = FileUploadSessionStatus.UPLOADING.name();
    private static final String STATUS_CONFIRMING = FileUploadSessionStatus.CONFIRMING.name();
    private static final String STATUS_ABORTED = FileUploadSessionStatus.ABORTED.name();

    private static final DefaultRedisScript<Long> CREATE_SCRIPT = new DefaultRedisScript<>(
            "redis.call('HSET', KEYS[1], 'payload', ARGV[1], 'status', ARGV[2], 'tenantId', ARGV[3], 'userId', ARGV[4], 'parts', '') "
                    + "redis.call('PEXPIRE', KEYS[1], tonumber(ARGV[5])) "
                    + "return 1",
            Long.class
    );

    private static final DefaultRedisScript<Long> MARK_PART_SCRIPT = new DefaultRedisScript<>(
            "if redis.call('EXISTS', KEYS[1]) == 0 then return 0 end "
                    + "local st = redis.call('HGET', KEYS[1], 'status') "
                    + "local tid = redis.call('HGET', KEYS[1], 'tenantId') "
                    + "local uid = redis.call('HGET', KEYS[1], 'userId') "
                    + "if st ~= ARGV[1] or tid ~= ARGV[2] or uid ~= ARGV[3] then return -1 end "
                    + "local parts = redis.call('HGET', KEYS[1], 'parts') or '' "
                    + "local token = ',' .. ARGV[4] .. ',' "
                    + "if string.find(',' .. parts .. ',', token, 1, true) == nil then "
                    + "  if parts == '' then parts = ARGV[4] else parts = parts .. ',' .. ARGV[4] end "
                    + "  redis.call('HSET', KEYS[1], 'parts', parts) "
                    + "end "
                    + "return 1",
            Long.class
    );

    private static final DefaultRedisScript<String> TRANSITION_SCRIPT = new DefaultRedisScript<>(
            "if redis.call('EXISTS', KEYS[1]) == 0 then return '__MISSING__' end "
                    + "local st = redis.call('HGET', KEYS[1], 'status') "
                    + "local tid = redis.call('HGET', KEYS[1], 'tenantId') "
                    + "local uid = redis.call('HGET', KEYS[1], 'userId') "
                    + "if st ~= ARGV[1] or tid ~= ARGV[2] or uid ~= ARGV[3] then return '__INVALID__' end "
                    + "redis.call('HSET', KEYS[1], 'status', ARGV[4]) "
                    + "local payload = redis.call('HGET', KEYS[1], 'payload') or '' "
                    + "local parts = redis.call('HGET', KEYS[1], 'parts') or '' "
                    + "return payload .. '\\n' .. parts",
            String.class
    );

    private final StringRedisTemplate redisTemplate;
    private final ObjectMapper objectMapper;

    /**
     * 构造 Redis 上传会话存储。
     *
     * @param redisTemplate StringRedisTemplate
     * @param objectMapper  JSON 序列化器
     */
    public RedisFileUploadSessionStore(StringRedisTemplate redisTemplate, ObjectMapper objectMapper) {
        this.redisTemplate = redisTemplate;
        this.objectMapper = objectMapper;
    }

    @Override
    public void create(FileUploadSession session, Duration ttl) {
        if (session == null || !StringUtils.hasText(session.getUploadToken())) {
            throw new IllegalArgumentException("上传会话与令牌不能为空");
        }
        long now = System.currentTimeMillis();
        long ttlMs = Math.max(1L, ttl.toMillis());
        session.setCreatedAtEpochMs(now);
        session.setExpireAtEpochMs(now + ttlMs);
        session.setStatus(FileUploadSessionStatus.UPLOADING);

        String payload = serialize(session);
        try {
            redisTemplate.execute(
                    CREATE_SCRIPT,
                    Collections.singletonList(sessionKey(session.getUploadToken())),
                    payload,
                    STATUS_UPLOADING,
                    String.valueOf(session.getTenantId()),
                    String.valueOf(session.getUserId()),
                    String.valueOf(ttlMs)
            );
        } catch (DataAccessException ex) {
            throw new BusinessException(ExtFileResultCode.FILE_STORAGE_UNAVAILABLE, "Redis 上传会话写入失败", ex);
        }
    }

    @Override
    public FileUploadSession get(String uploadToken) {
        if (!StringUtils.hasText(uploadToken)) {
            return null;
        }
        try {
            List<Object> values = redisTemplate.opsForHash().multiGet(
                    sessionKey(uploadToken),
                    List.of("payload", "status", "parts")
            );
            Object payloadObj = values.get(0);
            if (payloadObj == null) {
                return null;
            }
            FileUploadSession session = deserialize(String.valueOf(payloadObj));
            Object statusObj = values.get(1);
            if (statusObj != null) {
                session.setStatus(FileUploadSessionStatus.valueOf(String.valueOf(statusObj)));
            }
            Object partsObj = values.get(2);
            if (partsObj != null) {
                session.setUploadedParts(parseParts(String.valueOf(partsObj)));
            }
            return session;
        } catch (DataAccessException ex) {
            throw new BusinessException(ExtFileResultCode.FILE_STORAGE_UNAVAILABLE, "Redis 上传会话读取失败", ex);
        }
    }

    @Override
    public void markPartUploaded(String uploadToken, int partNumber, long tenantId, long userId) {
        if (!StringUtils.hasText(uploadToken)) {
            throw new BusinessException(ExtFileResultCode.UPLOAD_SESSION_INVALID);
        }
        Long res;
        try {
            res = redisTemplate.execute(
                    MARK_PART_SCRIPT,
                    Collections.singletonList(sessionKey(uploadToken)),
                    STATUS_UPLOADING,
                    String.valueOf(tenantId),
                    String.valueOf(userId),
                    String.valueOf(partNumber)
            );
        } catch (DataAccessException ex) {
            throw new BusinessException(ExtFileResultCode.FILE_STORAGE_UNAVAILABLE, "Redis 上传分片登记失败", ex);
        }
        if (res == null || res <= 0L) {
            throw new BusinessException(ExtFileResultCode.UPLOAD_SESSION_INVALID);
        }
    }

    @Override
    public FileUploadSession tryAcquireConfirm(String uploadToken, long tenantId, long userId) {
        return transitionSession(uploadToken, tenantId, userId, STATUS_CONFIRMING, FileUploadSessionStatus.CONFIRMING);
    }

    @Override
    public FileUploadSession tryAcquireAbort(String uploadToken, long tenantId, long userId) {
        return transitionSession(uploadToken, tenantId, userId, STATUS_ABORTED, FileUploadSessionStatus.ABORTED);
    }

    @Override
    public void markCompleted(String uploadToken) {
        delete(uploadToken);
    }

    @Override
    public void delete(String uploadToken) {
        if (!StringUtils.hasText(uploadToken)) {
            return;
        }
        try {
            redisTemplate.delete(sessionKey(uploadToken));
        } catch (DataAccessException ex) {
            throw new BusinessException(ExtFileResultCode.FILE_STORAGE_UNAVAILABLE, "Redis 上传会话清理失败", ex);
        }
    }

    private FileUploadSession transitionSession(
            String uploadToken,
            long tenantId,
            long userId,
            String targetStatusName,
            FileUploadSessionStatus targetStatus
    ) {
        if (!StringUtils.hasText(uploadToken)) {
            throw new BusinessException(ExtFileResultCode.UPLOAD_SESSION_INVALID);
        }
        String result;
        try {
            result = redisTemplate.execute(
                    TRANSITION_SCRIPT,
                    Collections.singletonList(sessionKey(uploadToken)),
                    STATUS_UPLOADING,
                    String.valueOf(tenantId),
                    String.valueOf(userId),
                    targetStatusName
            );
        } catch (DataAccessException ex) {
            throw new BusinessException(ExtFileResultCode.FILE_STORAGE_UNAVAILABLE, "Redis 上传会话状态抢占失败", ex);
        }
        if (result == null || "__MISSING__".equals(result) || "__INVALID__".equals(result)) {
            throw new BusinessException(ExtFileResultCode.UPLOAD_SESSION_INVALID);
        }
        int splitIdx = result.lastIndexOf('\n');
        String payloadJson = splitIdx >= 0 ? result.substring(0, splitIdx) : result;
        String partsCsv = splitIdx >= 0 ? result.substring(splitIdx + 1) : "";
        FileUploadSession session = deserialize(payloadJson);
        session.setStatus(targetStatus);
        session.setUploadedParts(parseParts(partsCsv));
        return session;
    }

    private static String sessionKey(String uploadToken) {
        return KEY_PREFIX + uploadToken.trim();
    }

    private String serialize(FileUploadSession session) {
        try {
            return objectMapper.writeValueAsString(session);
        } catch (JsonProcessingException ex) {
            throw new BusinessException(ExtFileResultCode.FILE_STORAGE_UNAVAILABLE, "序列化上传会话失败", ex);
        }
    }

    private FileUploadSession deserialize(String payloadJson) {
        try {
            return objectMapper.readValue(payloadJson, FileUploadSession.class);
        } catch (JsonProcessingException ex) {
            throw new BusinessException(ExtFileResultCode.FILE_STORAGE_UNAVAILABLE, "反序列化上传会话失败", ex);
        }
    }

    private static Set<Integer> parseParts(String csv) {
        Set<Integer> parts = new LinkedHashSet<>();
        if (!StringUtils.hasText(csv)) {
            return parts;
        }
        for (String item : csv.split(",")) {
            if (StringUtils.hasText(item)) {
                parts.add(Integer.parseInt(item.trim()));
            }
        }
        return parts;
    }
}
