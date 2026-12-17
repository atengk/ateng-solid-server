package io.github.atengk.solid.ext.ai.session;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.github.atengk.boot.core.exception.BusinessException;
import io.github.atengk.solid.ext.ai.enums.ExtAiResultCode;
import lombok.RequiredArgsConstructor;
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
 * 基于 Redis Hash 与原子 Lua 脚本的分布式知识库上传会话存储（严格校验租户、知识库与操作人，失败 Fail-Closed）。
 *
 * @author Ateng
 * @since 2026-12-17
 */
@RequiredArgsConstructor
public class RedisAiUploadSessionStore implements AiUploadSessionStore {

    private static final String KEY_PREFIX = "solid:ext:ai:kb-upload-session:";
    private static final String RESULT_MISSING = "__MISSING__";
    private static final String RESULT_CONFLICT = "__CONFLICT__";

    private static final DefaultRedisScript<Long> CREATE_SCRIPT = new DefaultRedisScript<>(
            "redis.call('HSET', KEYS[1], 'payload', ARGV[1], 'status', ARGV[2], "
                    + "'tenantId', ARGV[3], 'kbId', ARGV[4], 'userId', ARGV[5], 'parts', '') "
                    + "redis.call('PEXPIRE', KEYS[1], tonumber(ARGV[6])) "
                    + "return 1",
            Long.class
    );

    private static final DefaultRedisScript<Long> MARK_PART_SCRIPT = new DefaultRedisScript<>(
            "if redis.call('EXISTS', KEYS[1]) == 0 then return 0 end "
                    + "if redis.call('HGET', KEYS[1], 'tenantId') ~= ARGV[2] "
                    + "   or redis.call('HGET', KEYS[1], 'kbId') ~= ARGV[3] "
                    + "   or redis.call('HGET', KEYS[1], 'userId') ~= ARGV[4] then return 0 end "
                    + "if redis.call('HGET', KEYS[1], 'status') ~= ARGV[1] then return -1 end "
                    + "local parts = redis.call('HGET', KEYS[1], 'parts') or '' "
                    + "local token = ',' .. ARGV[5] .. ',' "
                    + "if string.find(',' .. parts .. ',', token, 1, true) == nil then "
                    + "  if parts == '' then parts = ARGV[5] else parts = parts .. ',' .. ARGV[5] end "
                    + "  redis.call('HSET', KEYS[1], 'parts', parts) "
                    + "end "
                    + "return 1",
            Long.class
    );

    private static final DefaultRedisScript<String> CONSUME_SCRIPT = new DefaultRedisScript<>(
            "if redis.call('EXISTS', KEYS[1]) == 0 then return '__MISSING__' end "
                    + "if redis.call('HGET', KEYS[1], 'tenantId') ~= ARGV[1] "
                    + "   or redis.call('HGET', KEYS[1], 'kbId') ~= ARGV[2] "
                    + "   or redis.call('HGET', KEYS[1], 'userId') ~= ARGV[3] then return '__MISSING__' end "
                    + "local st = redis.call('HGET', KEYS[1], 'status') "
                    + "if st ~= 'INIT' then return '__CONFLICT__' end "
                    + "redis.call('HSET', KEYS[1], 'status', 'CONSUMING') "
                    + "local payload = redis.call('HGET', KEYS[1], 'payload') or '' "
                    + "local parts = redis.call('HGET', KEYS[1], 'parts') or '' "
                    + "return payload .. '\\n' .. parts",
            String.class
    );

    private final StringRedisTemplate redisTemplate;
    private final ObjectMapper objectMapper;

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

        try {
            redisTemplate.execute(
                    CREATE_SCRIPT,
                    Collections.singletonList(sessionKey(session.getUploadToken())),
                    serialize(session),
                    AiUploadSessionStatus.INIT.name(),
                    String.valueOf(session.getTenantId()),
                    String.valueOf(session.getKbId()),
                    String.valueOf(session.getOperatorUserId()),
                    String.valueOf(ttlMs)
            );
        } catch (DataAccessException ex) {
            throw new BusinessException(ExtAiResultCode.AI_KB_UPLOAD_SESSION_INVALID, "Redis 上传会话写入失败", ex);
        }
    }

    @Override
    public AiUploadSession get(String uploadToken) {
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
            AiUploadSession session = deserialize(String.valueOf(payloadObj));
            if (values.get(1) != null) {
                session.setStatus(AiUploadSessionStatus.valueOf(String.valueOf(values.get(1))));
            }
            if (values.get(2) != null) {
                session.setUploadedParts(parseParts(String.valueOf(values.get(2))));
            }
            return session;
        } catch (DataAccessException ex) {
            throw new BusinessException(ExtAiResultCode.AI_KB_UPLOAD_SESSION_INVALID, "Redis 上传会话读取失败", ex);
        }
    }

    @Override
    public void markPartUploaded(String uploadToken, int partNumber, long tenantId, long kbId, long userId) {
        if (!StringUtils.hasText(uploadToken)) {
            throw new BusinessException(ExtAiResultCode.AI_KB_UPLOAD_SESSION_INVALID);
        }
        Long res;
        try {
            res = redisTemplate.execute(
                    MARK_PART_SCRIPT,
                    Collections.singletonList(sessionKey(uploadToken)),
                    AiUploadSessionStatus.INIT.name(),
                    String.valueOf(tenantId),
                    String.valueOf(kbId),
                    String.valueOf(userId),
                    String.valueOf(partNumber)
            );
        } catch (DataAccessException ex) {
            throw new BusinessException(ExtAiResultCode.AI_KB_UPLOAD_SESSION_INVALID, "Redis 上传分片登记失败", ex);
        }
        if (res == null || res <= 0L) {
            throw new BusinessException(ExtAiResultCode.AI_KB_UPLOAD_SESSION_INVALID);
        }
    }

    @Override
    public AiUploadSession tryAcquireConsume(String uploadToken, long tenantId, long kbId, long userId) {
        if (!StringUtils.hasText(uploadToken)) {
            throw new BusinessException(ExtAiResultCode.AI_KB_UPLOAD_SESSION_INVALID);
        }
        String result;
        try {
            result = redisTemplate.execute(
                    CONSUME_SCRIPT,
                    Collections.singletonList(sessionKey(uploadToken)),
                    String.valueOf(tenantId),
                    String.valueOf(kbId),
                    String.valueOf(userId)
            );
        } catch (DataAccessException ex) {
            throw new BusinessException(ExtAiResultCode.AI_KB_UPLOAD_SESSION_INVALID, "Redis 上传会话原子消费失败", ex);
        }
        if (result == null || RESULT_MISSING.equals(result) || RESULT_CONFLICT.equals(result)) {
            throw new BusinessException(ExtAiResultCode.AI_KB_UPLOAD_SESSION_INVALID);
        }
        int splitIdx = result.lastIndexOf('\n');
        String payloadJson = splitIdx >= 0 ? result.substring(0, splitIdx) : result;
        String partsCsv = splitIdx >= 0 ? result.substring(splitIdx + 1) : "";
        AiUploadSession session = deserialize(payloadJson);
        session.setStatus(AiUploadSessionStatus.CONSUMING);
        session.setUploadedParts(parseParts(partsCsv));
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
            throw new BusinessException(ExtAiResultCode.AI_KB_UPLOAD_SESSION_INVALID, "Redis 上传会话清理失败", ex);
        }
    }

    private static String sessionKey(String uploadToken) {
        return KEY_PREFIX + uploadToken.trim();
    }

    private String serialize(AiUploadSession session) {
        try {
            return objectMapper.writeValueAsString(session);
        } catch (JsonProcessingException ex) {
            throw new BusinessException(ExtAiResultCode.AI_KB_UPLOAD_SESSION_INVALID, "序列化上传会话失败", ex);
        }
    }

    private AiUploadSession deserialize(String payloadJson) {
        try {
            return objectMapper.readValue(payloadJson, AiUploadSession.class);
        } catch (JsonProcessingException ex) {
            throw new BusinessException(ExtAiResultCode.AI_KB_UPLOAD_SESSION_INVALID, "反序列化上传会话失败", ex);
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
