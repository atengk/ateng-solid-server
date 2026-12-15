package io.github.atengk.solid.ext.workflow.attachment;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.github.atengk.boot.core.exception.BusinessException;
import io.github.atengk.solid.ext.workflow.api.result.ExtWorkflowResultCode;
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
 * 基于 Redis Hash 与原子 Lua 脚本的分布式审批附件上传会话存储（Redis 故障严格 Fail-Closed 抛出 {@code 120025}）。
 *
 * @author Ateng
 * @since 2026-12-15
 */
public class RedisWorkflowAttachmentUploadSessionStore implements WorkflowAttachmentUploadSessionStore {

    private static final String KEY_PREFIX = "solid:ext:workflow:upload-session:";
    private static final String STATUS_INIT = "INIT";
    private static final String STATUS_COMPLETING = "COMPLETING";
    private static final String RESULT_MISSING = "__MISSING__";
    private static final String RESULT_CONFLICT = "__CONFLICT__";

    private static final DefaultRedisScript<Long> CREATE_SCRIPT = new DefaultRedisScript<>(
            "redis.call('HSET', KEYS[1], 'payload', ARGV[1], 'status', ARGV[2], "
                    + "'tenantId', ARGV[3], 'uploaderId', ARGV[4], 'parts', '') "
                    + "redis.call('PEXPIRE', KEYS[1], tonumber(ARGV[5])) "
                    + "return 1",
            Long.class
    );

    private static final DefaultRedisScript<Long> MARK_PART_SCRIPT = new DefaultRedisScript<>(
            "if redis.call('EXISTS', KEYS[1]) == 0 then return 0 end "
                    + "local tid = redis.call('HGET', KEYS[1], 'tenantId') "
                    + "local uid = redis.call('HGET', KEYS[1], 'uploaderId') "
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

    private static final DefaultRedisScript<String> COMPLETE_SCRIPT = new DefaultRedisScript<>(
            "if redis.call('EXISTS', KEYS[1]) == 0 then return '__MISSING__' end "
                    + "local tid = redis.call('HGET', KEYS[1], 'tenantId') "
                    + "local uid = redis.call('HGET', KEYS[1], 'uploaderId') "
                    + "if tid ~= ARGV[2] or uid ~= ARGV[3] then return '__MISSING__' end "
                    + "local st = redis.call('HGET', KEYS[1], 'status') "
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
    public RedisWorkflowAttachmentUploadSessionStore(StringRedisTemplate redisTemplate, ObjectMapper objectMapper) {
        this.redisTemplate = redisTemplate;
        this.objectMapper = objectMapper != null ? objectMapper : new ObjectMapper();
    }

    @Override
    public void create(WorkflowAttachmentUploadSession session, Duration ttl) {
        if (session == null || !StringUtils.hasText(session.getUploadToken())) {
            throw new IllegalArgumentException("上传会话与令牌不能为空");
        }
        long now = System.currentTimeMillis();
        long ttlMs = Math.max(1L, ttl.toMillis());
        session.setCreatedAtEpochMs(now);
        session.setExpireAtEpochMs(now + ttlMs);
        session.setStatus(STATUS_INIT);

        String payload = serialize(session);
        try {
            redisTemplate.execute(
                    CREATE_SCRIPT,
                    Collections.singletonList(sessionKey(session.getUploadToken())),
                    payload,
                    STATUS_INIT,
                    String.valueOf(session.getTenantId()),
                    String.valueOf(session.getUploaderId()),
                    String.valueOf(ttlMs)
            );
        } catch (DataAccessException ex) {
            throw new BusinessException(ExtWorkflowResultCode.UPLOAD_SESSION_UNAVAILABLE, "Redis 上传会话写入失败", ex);
        }
    }

    @Override
    public WorkflowAttachmentUploadSession get(String uploadToken) {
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
            WorkflowAttachmentUploadSession session = deserialize(String.valueOf(payloadObj));
            if (values.get(1) != null) {
                session.setStatus(String.valueOf(values.get(1)));
            }
            if (values.get(2) != null) {
                session.setUploadedParts(parseParts(String.valueOf(values.get(2))));
            }
            return session;
        } catch (DataAccessException ex) {
            throw new BusinessException(ExtWorkflowResultCode.UPLOAD_SESSION_UNAVAILABLE, "Redis 上传会话读取失败", ex);
        }
    }

    @Override
    public void markPartUploaded(String uploadToken, int partNumber, long tenantId, long uploaderId) {
        if (!StringUtils.hasText(uploadToken)) {
            throw new BusinessException(ExtWorkflowResultCode.ATTACHMENT_UPLOAD_INVALID, "上传会话令牌不能为空");
        }
        Long res;
        try {
            res = redisTemplate.execute(
                    MARK_PART_SCRIPT,
                    Collections.singletonList(sessionKey(uploadToken)),
                    STATUS_INIT,
                    String.valueOf(tenantId),
                    String.valueOf(uploaderId),
                    String.valueOf(partNumber)
            );
        } catch (DataAccessException ex) {
            throw new BusinessException(ExtWorkflowResultCode.UPLOAD_SESSION_UNAVAILABLE, "Redis 上传分片登记失败", ex);
        }
        if (res == null || res == 0L) {
            throw new BusinessException(ExtWorkflowResultCode.ATTACHMENT_UPLOAD_INVALID, "上传会话不存在或已过期");
        }
        if (res < 0L) {
            throw new BusinessException(ExtWorkflowResultCode.ATTACHMENT_UPLOAD_INVALID, "上传会话状态不允许继续写入分片");
        }
    }

    @Override
    public WorkflowAttachmentUploadSession tryAcquireComplete(String uploadToken, long tenantId, long uploaderId) {
        if (!StringUtils.hasText(uploadToken)) {
            throw new BusinessException(ExtWorkflowResultCode.ATTACHMENT_UPLOAD_INVALID, "上传会话令牌不能为空");
        }
        String res;
        try {
            res = redisTemplate.execute(
                    COMPLETE_SCRIPT,
                    Collections.singletonList(sessionKey(uploadToken)),
                    STATUS_INIT,
                    String.valueOf(tenantId),
                    String.valueOf(uploaderId),
                    STATUS_COMPLETING
            );
        } catch (DataAccessException ex) {
            throw new BusinessException(ExtWorkflowResultCode.UPLOAD_SESSION_UNAVAILABLE, "Redis 上传会话抢占失败", ex);
        }
        if (!StringUtils.hasText(res) || RESULT_MISSING.equals(res)) {
            throw new BusinessException(ExtWorkflowResultCode.ATTACHMENT_UPLOAD_INVALID, "上传会话不存在、无权访问或已过期");
        }
        if (RESULT_CONFLICT.equals(res)) {
            throw new BusinessException(ExtWorkflowResultCode.ATTACHMENT_UPLOAD_INVALID, "上传会话已被消费或正在处理");
        }
        int sepIdx = res.indexOf('\n');
        String payload = sepIdx >= 0 ? res.substring(0, sepIdx) : res;
        String partsStr = sepIdx >= 0 ? res.substring(sepIdx + 1) : "";
        WorkflowAttachmentUploadSession session = deserialize(payload);
        session.setStatus(STATUS_COMPLETING);
        session.setUploadedParts(parseParts(partsStr));
        return session;
    }

    @Override
    public void delete(String uploadToken) {
        if (!StringUtils.hasText(uploadToken)) {
            return;
        }
        try {
            redisTemplate.delete(sessionKey(uploadToken));
        } catch (DataAccessException ex) {
            throw new BusinessException(ExtWorkflowResultCode.UPLOAD_SESSION_UNAVAILABLE, "Redis 上传会话清理失败", ex);
        }
    }

    private String serialize(WorkflowAttachmentUploadSession session) {
        try {
            return objectMapper.writeValueAsString(session);
        } catch (JsonProcessingException ex) {
            throw new IllegalStateException("序列化上传会话失败", ex);
        }
    }

    private WorkflowAttachmentUploadSession deserialize(String payload) {
        try {
            return objectMapper.readValue(payload, WorkflowAttachmentUploadSession.class);
        } catch (JsonProcessingException ex) {
            throw new IllegalStateException("反序列化上传会话失败", ex);
        }
    }

    private static Set<Integer> parseParts(String raw) {
        if (!StringUtils.hasText(raw)) {
            return new LinkedHashSet<>();
        }
        Set<Integer> parts = new LinkedHashSet<>();
        for (String item : raw.split(",")) {
            if (!StringUtils.hasText(item)) {
                continue;
            }
            try {
                parts.add(Integer.parseInt(item.trim()));
            } catch (NumberFormatException ignored) {
                // 忽略异常片段
            }
        }
        return parts;
    }

    private static String sessionKey(String uploadToken) {
        return KEY_PREFIX + uploadToken.trim();
    }
}
