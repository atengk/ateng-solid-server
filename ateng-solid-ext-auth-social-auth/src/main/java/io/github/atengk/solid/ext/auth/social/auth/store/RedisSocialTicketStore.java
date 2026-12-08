package io.github.atengk.solid.ext.auth.social.auth.store;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.github.atengk.boot.core.exception.BusinessException;
import io.github.atengk.boot.social.support.SocialRandomUtil;
import io.github.atengk.solid.ext.auth.social.api.result.ExtAuthSocialResultCode;
import lombok.extern.slf4j.Slf4j;
import org.springframework.dao.DataAccessException;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.script.DefaultRedisScript;
import org.springframework.util.StringUtils;

import java.time.Duration;
import java.util.Collections;

/**
 * 基于 {@link StringRedisTemplate} 与单条 Lua 脚本的分布式一次性社交票据存储。
 * <p>
 * 严格遵循 Fail-Closed 策略：遇 Redis {@link DataAccessException} 直接抛出 {@code 113010 SOCIAL_STORE_UNAVAILABLE}，
 * 严禁静默降级为单机内存存储。
 * </p>
 *
 * @author Ateng
 * @since 2026-12-08
 */
@Slf4j
public class RedisSocialTicketStore implements SocialTicketStore {

    /**
     * 直登票据 Redis 键前缀
     */
    public static final String LOGIN_TICKET_KEY_PREFIX = "solid:ext:auth-social:login-ticket:";

    /**
     * 首登绑定票据 Redis 键前缀
     */
    public static final String BIND_TICKET_KEY_PREFIX = "solid:ext:auth-social:bind-ticket:";

    private static final Duration DEFAULT_LOGIN_TTL = Duration.ofSeconds(60);
    private static final Duration DEFAULT_BIND_TTL = Duration.ofSeconds(600);

    private static final DefaultRedisScript<String> GET_AND_DELETE_SCRIPT = createGetAndDeleteScript();

    private final StringRedisTemplate stringRedisTemplate;
    private final ObjectMapper objectMapper;

    /**
     * 构造分布式社交票据存储实例。
     *
     * @param stringRedisTemplate 字符串 Redis 模板
     * @param objectMapper        JSON 序列化器
     */
    public RedisSocialTicketStore(StringRedisTemplate stringRedisTemplate, ObjectMapper objectMapper) {
        this.stringRedisTemplate = stringRedisTemplate;
        this.objectMapper = objectMapper != null ? objectMapper : new ObjectMapper();
    }

    @Override
    public String issueLoginTicket(SocialLoginTicketPayload payload, Duration ttl) {
        if (payload == null) {
            throw new IllegalArgumentException("socialLoginTicket 载荷不能为空");
        }
        return savePayload(LOGIN_TICKET_KEY_PREFIX, payload, ttl != null ? ttl : DEFAULT_LOGIN_TTL);
    }

    @Override
    public SocialLoginTicketPayload consumeLoginTicket(String ticket) {
        return consumePayload(LOGIN_TICKET_KEY_PREFIX, ticket, SocialLoginTicketPayload.class);
    }

    @Override
    public String issueBindTicket(SocialBindTicketPayload payload, Duration ttl) {
        if (payload == null) {
            throw new IllegalArgumentException("socialBindTicket 载荷不能为空");
        }
        return savePayload(BIND_TICKET_KEY_PREFIX, payload, ttl != null ? ttl : DEFAULT_BIND_TTL);
    }

    @Override
    public SocialBindTicketPayload consumeBindTicket(String ticket) {
        return consumePayload(BIND_TICKET_KEY_PREFIX, ticket, SocialBindTicketPayload.class);
    }

    private String savePayload(String keyPrefix, Object payload, Duration ttl) {
        String token = SocialRandomUtil.generateSecureToken();
        String key = keyPrefix + token;
        String serialized = serialize(payload);
        Duration effectiveTtl = ttl.isNegative() || ttl.isZero() ? Duration.ofSeconds(1) : ttl;
        try {
            stringRedisTemplate.opsForValue().set(key, serialized, effectiveTtl);
            return token;
        } catch (DataAccessException ex) {
            throw new BusinessException(ExtAuthSocialResultCode.SOCIAL_STORE_UNAVAILABLE, ex);
        }
    }

    private <T> T consumePayload(String keyPrefix, String ticket, Class<T> payloadType) {
        if (!StringUtils.hasText(ticket)) {
            return null;
        }
        String key = keyPrefix + ticket.trim();
        String rawJson;
        try {
            rawJson = stringRedisTemplate.execute(GET_AND_DELETE_SCRIPT, Collections.singletonList(key));
        } catch (DataAccessException ex) {
            throw new BusinessException(ExtAuthSocialResultCode.SOCIAL_STORE_UNAVAILABLE, ex);
        }
        if (!StringUtils.hasText(rawJson)) {
            return null;
        }
        try {
            return objectMapper.readValue(rawJson, payloadType);
        } catch (JsonProcessingException ex) {
            log.warn("反序列化社交票据载荷失败（已按失效票据销毁）: payloadType={}", payloadType.getSimpleName(), ex);
            return null;
        }
    }

    private String serialize(Object payload) {
        try {
            return objectMapper.writeValueAsString(payload);
        } catch (JsonProcessingException ex) {
            throw new IllegalStateException("序列化社交票据载荷失败", ex);
        }
    }

    private static DefaultRedisScript<String> createGetAndDeleteScript() {
        DefaultRedisScript<String> script = new DefaultRedisScript<>();
        script.setScriptText("""
                local val = redis.call('GET', KEYS[1])
                if val then
                    redis.call('DEL', KEYS[1])
                end
                return val
                """);
        script.setResultType(String.class);
        return script;
    }
}
