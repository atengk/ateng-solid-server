package io.github.atengk.solid.ext.taskcenter.session;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.github.atengk.boot.core.exception.BusinessException;
import io.github.atengk.solid.ext.taskcenter.enums.ExtTaskCenterResultCode;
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
 * 基于 Redis Hash 与原子 Lua 脚本的高可用分布式上传会话存储（Redis 故障严格 Fail-Closed 抛出 {@code 119017}）。
 *
 * @author Ateng
 * @since 2026-12-15
 */
public class RedisTaskUploadSessionStore implements TaskUploadSessionStore {

    private static final String KEY_PREFIX = "solid:ext:task-center:upload-session:";
    private static final String STATUS_INIT = TaskUploadSessionStatus.INIT.name();
    private static final String STATUS_CONSUMING = TaskUploadSessionStatus.CONSUMING.name();
    private static final String STATUS_ABORTED = TaskUploadSessionStatus.ABORTED.name();

    private static final String RESULT_MISSING = "__MISSING__";
    private static final String RESULT_CONFLICT = "__CONFLICT__";
    private static final String RESULT_ALREADY_ABORTED = "__ABORTED__";

    private static final DefaultRedisScript<Long> CREATE_SCRIPT = new DefaultRedisScript<>(
            "redis.call('HSET', KEYS[1], 'payload', ARGV[1], 'status', ARGV[2], "
                    + "'tenantId', ARGV[3], 'userId', ARGV[4], 'taskCode', ARGV[5], 'parts', '') "
                    + "redis.call('PEXPIRE', KEYS[1], tonumber(ARGV[6])) "
                    + "return 1",
            Long.class
    );

    private static final DefaultRedisScript<Long> MARK_PART_SCRIPT = new DefaultRedisScript<>(
            "if redis.call('EXISTS', KEYS[1]) == 0 then return 0 end "
                    + "local tid = redis.call('HGET', KEYS[1], 'tenantId') "
                    + "local uid = redis.call('HGET', KEYS[1], 'userId') "
                    + "if tid ~= ARGV[2] or uid ~= ARGV[3] then return 0 end "
                    + "local st = redis.call('HGET', KEYS[1], 'status') "
                    + "if st ~= ARGV[1] then return -1 end "
                    + "local parts = redis.call('HGET', KEYS[1], 'parts') or '' "
                    + "local token = ',' .. ARGV[4] .. ',' "
                    + "if string.find(',' .. parts .. ',', token, 1, true) == nil then "
                    + "  if parts == '' then parts = ARGV[4] else parts = parts .. ',' .. ARGV[4] end "
                    + "  redis.call('HSET', KEYS[1], 'parts', parts) "
                    + "end "
                    + "return 1",
            Long.class
    );

    private static final DefaultRedisScript<String> CONSUME_SCRIPT = new DefaultRedisScript<>(
            "if redis.call('EXISTS', KEYS[1]) == 0 then return '__MISSING__' end "
                    + "local tid = redis.call('HGET', KEYS[1], 'tenantId') "
                    + "local uid = redis.call('HGET', KEYS[1], 'userId') "
                    + "local tcode = redis.call('HGET', KEYS[1], 'taskCode') "
                    + "if tid ~= ARGV[2] or uid ~= ARGV[3] or tcode ~= ARGV[4] then return '__MISSING__' end "
                    + "local st = redis.call('HGET', KEYS[1], 'status') "
                    + "if st ~= ARGV[1] then return '__CONFLICT__' end "
                    + "redis.call('HSET', KEYS[1], 'status', ARGV[5]) "
                    + "local payload = redis.call('HGET', KEYS[1], 'payload') or '' "
                    + "local parts = redis.call('HGET', KEYS[1], 'parts') or '' "
                    + "return payload .. '\\n' .. parts",
            String.class
    );

    private static final DefaultRedisScript<String> ABORT_SCRIPT = new DefaultRedisScript<>(
            "if redis.call('EXISTS', KEYS[1]) == 0 then return '__MISSING__' end "
                    + "local tid = redis.call('HGET', KEYS[1], 'tenantId') "
                    + "local uid = redis.call('HGET', KEYS[1], 'userId') "
                    + "if tid ~= ARGV[2] or uid ~= ARGV[3] then return '__DENIED__' end "
                    + "local st = redis.call('HGET', KEYS[1], 'status') "
                    + "if st == ARGV[4] then return '__ABORTED__' end "
                    + "if st ~= ARGV[1] then return '__CONFLICT__' end "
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
    public RedisTaskUploadSessionStore(StringRedisTemplate redisTemplate, ObjectMapper objectMapper) {
        this.redisTemplate = redisTemplate;
        this.objectMapper = objectMapper;
    }

    @Override
    public void create(TaskUploadSession session, Duration ttl) {
        if (session == null || !StringUtils.hasText(session.getUploadToken())) {
            throw new IllegalArgumentException("上传会话与令牌不能为空");
        }
        long now = System.currentTimeMillis();
        long ttlMs = Math.max(1L, ttl.toMillis());
        session.setCreatedAtEpochMs(now);
        session.setExpireAtEpochMs(now + ttlMs);
        session.setStatus(TaskUploadSessionStatus.INIT);

        String payload = serialize(session);
        try {
            redisTemplate.execute(
                    CREATE_SCRIPT,
                    Collections.singletonList(sessionKey(session.getUploadToken())),
                    payload,
                    STATUS_INIT,
                    String.valueOf(session.getTenantId()),
                    String.valueOf(session.getOperatorUserId()),
                    session.getTaskCode(),
                    String.valueOf(ttlMs)
            );
        } catch (DataAccessException ex) {
            throw new BusinessException(ExtTaskCenterResultCode.TASK_UPLOAD_SESSION_STORE_UNAVAILABLE, "Redis 上传会话写入失败", ex);
        }
    }

    @Override
    public TaskUploadSession get(String uploadToken) {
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
            TaskUploadSession session = deserialize(String.valueOf(payloadObj));
            Object statusObj = values.get(1);
            if (statusObj != null) {
                session.setStatus(TaskUploadSessionStatus.valueOf(String.valueOf(statusObj)));
            }
            Object partsObj = values.get(2);
            if (partsObj != null) {
                session.setUploadedParts(parseParts(String.valueOf(partsObj)));
            }
            return session;
        } catch (DataAccessException ex) {
            throw new BusinessException(ExtTaskCenterResultCode.TASK_UPLOAD_SESSION_STORE_UNAVAILABLE, "Redis 上传会话读取失败", ex);
        }
    }

    @Override
    public void markPartUploaded(String uploadToken, int partNumber, long tenantId, long userId) {
        if (!StringUtils.hasText(uploadToken)) {
            throw new BusinessException(ExtTaskCenterResultCode.TASK_UPLOAD_SESSION_NOT_FOUND);
        }
        Long res;
        try {
            res = redisTemplate.execute(
                    MARK_PART_SCRIPT,
                    Collections.singletonList(sessionKey(uploadToken)),
                    STATUS_INIT,
                    String.valueOf(tenantId),
                    String.valueOf(userId),
                    String.valueOf(partNumber)
            );
        } catch (DataAccessException ex) {
            throw new BusinessException(ExtTaskCenterResultCode.TASK_UPLOAD_SESSION_STORE_UNAVAILABLE, "Redis 上传分片登记失败", ex);
        }
        if (res == null || res == 0L) {
            throw new BusinessException(ExtTaskCenterResultCode.TASK_UPLOAD_SESSION_NOT_FOUND);
        }
        if (res < 0L) {
            throw new BusinessException(ExtTaskCenterResultCode.TASK_UPLOAD_SESSION_CONFLICT);
        }
    }

    @Override
    public TaskUploadSession tryAcquireConsume(String uploadToken, long tenantId, long userId, String taskCode) {
        if (!StringUtils.hasText(uploadToken) || !StringUtils.hasText(taskCode)) {
            throw new BusinessException(ExtTaskCenterResultCode.TASK_UPLOAD_SESSION_NOT_FOUND);
        }
        String result;
        try {
            result = redisTemplate.execute(
                    CONSUME_SCRIPT,
                    Collections.singletonList(sessionKey(uploadToken)),
                    STATUS_INIT,
                    String.valueOf(tenantId),
                    String.valueOf(userId),
                    taskCode,
                    STATUS_CONSUMING
            );
        } catch (DataAccessException ex) {
            throw new BusinessException(ExtTaskCenterResultCode.TASK_UPLOAD_SESSION_STORE_UNAVAILABLE, "Redis 上传会话原子消费失败", ex);
        }
        if (result == null || RESULT_MISSING.equals(result)) {
            throw new BusinessException(ExtTaskCenterResultCode.TASK_UPLOAD_SESSION_NOT_FOUND);
        }
        if (RESULT_CONFLICT.equals(result)) {
            throw new BusinessException(ExtTaskCenterResultCode.TASK_UPLOAD_SESSION_CONFLICT);
        }
        return parseTransitionPayload(result, TaskUploadSessionStatus.CONSUMING);
    }

    @Override
    public TaskUploadSession tryAcquireAbort(String uploadToken, long tenantId, long userId) {
        if (!StringUtils.hasText(uploadToken)) {
            return null;
        }
        String result;
        try {
            result = redisTemplate.execute(
                    ABORT_SCRIPT,
                    Collections.singletonList(sessionKey(uploadToken)),
                    STATUS_INIT,
                    String.valueOf(tenantId),
                    String.valueOf(userId),
                    STATUS_ABORTED
            );
        } catch (DataAccessException ex) {
            throw new BusinessException(ExtTaskCenterResultCode.TASK_UPLOAD_SESSION_STORE_UNAVAILABLE, "Redis 上传会话中止抢占失败", ex);
        }
        if (result == null || RESULT_MISSING.equals(result) || RESULT_ALREADY_ABORTED.equals(result)) {
            return null;
        }
        if ("__DENIED__".equals(result)) {
            throw new BusinessException(ExtTaskCenterResultCode.TASK_UPLOAD_SESSION_NOT_FOUND);
        }
        if (RESULT_CONFLICT.equals(result)) {
            throw new BusinessException(ExtTaskCenterResultCode.TASK_UPLOAD_SESSION_CONFLICT);
        }
        return parseTransitionPayload(result, TaskUploadSessionStatus.ABORTED);
    }

    @Override
    public void delete(String uploadToken) {
        if (!StringUtils.hasText(uploadToken)) {
            return;
        }
        try {
            redisTemplate.delete(sessionKey(uploadToken));
        } catch (DataAccessException ex) {
            throw new BusinessException(ExtTaskCenterResultCode.TASK_UPLOAD_SESSION_STORE_UNAVAILABLE, "Redis 上传会话清理失败", ex);
        }
    }

    private TaskUploadSession parseTransitionPayload(String result, TaskUploadSessionStatus targetStatus) {
        int splitIdx = result.lastIndexOf('\n');
        String payloadJson = splitIdx >= 0 ? result.substring(0, splitIdx) : result;
        String partsCsv = splitIdx >= 0 ? result.substring(splitIdx + 1) : "";
        TaskUploadSession session = deserialize(payloadJson);
        session.setStatus(targetStatus);
        session.setUploadedParts(parseParts(partsCsv));
        return session;
    }

    private static String sessionKey(String uploadToken) {
        return KEY_PREFIX + uploadToken.trim();
    }

    private String serialize(TaskUploadSession session) {
        try {
            return objectMapper.writeValueAsString(session);
        } catch (JsonProcessingException ex) {
            throw new BusinessException(ExtTaskCenterResultCode.TASK_UPLOAD_SESSION_STORE_UNAVAILABLE, "序列化上传会话失败", ex);
        }
    }

    private TaskUploadSession deserialize(String payloadJson) {
        try {
            return objectMapper.readValue(payloadJson, TaskUploadSession.class);
        } catch (JsonProcessingException ex) {
            throw new BusinessException(ExtTaskCenterResultCode.TASK_UPLOAD_SESSION_STORE_UNAVAILABLE, "反序列化上传会话失败", ex);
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
