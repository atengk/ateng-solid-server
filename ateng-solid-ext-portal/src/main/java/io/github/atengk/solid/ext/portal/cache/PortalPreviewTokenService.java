package io.github.atengk.solid.ext.portal.cache;

import io.github.atengk.boot.core.exception.BusinessException;
import io.github.atengk.boot.core.util.JsonUtil;
import io.github.atengk.solid.ext.portal.enums.ExtPortalResultCode;
import io.github.atengk.solid.ext.portal.enums.PortalPreviewTargetTypeEnum;
import io.github.atengk.solid.ext.portal.properties.SolidExtPortalProperties;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.util.StringUtils;

import java.security.SecureRandom;
import java.time.Duration;
import java.time.LocalDateTime;
import java.util.Base64;
import java.util.Iterator;
import java.util.Map;
import java.util.Objects;
import java.util.concurrent.ConcurrentHashMap;

/**
 * 门户 10 分钟可重复刷新只读草稿预览令牌（{@code ptk_}）存储与核验服务（零 Servlet 依赖）。
 * <p>
 * 令牌强绑定 {@code (tenantId, siteId, targetType, targetId)}，有效期内支持反复刷新读取而不销毁，
 * 优先存入 Redis（满足集群与多实例共享），无 Redis 环境自动降级进程内有界短缓存；
 * 任何伪造、过期、跨租户或跨目标混用均硬拦截抛 {@code 131018}。
 * </p>
 *
 * @author Ateng
 * @since 2026-12-31
 */
@Slf4j
public class PortalPreviewTokenService {

    /**
     * 门户只读草稿预览令牌固定前缀
     */
    public static final String TOKEN_PREFIX = "ptk_";

    private static final String REDIS_KEY_PREFIX = "portal:preview:";
    private static final int TOKEN_RANDOM_BYTES = 32;
    private static final int MAX_LOCAL_TOKENS = 4_096;

    private final SolidExtPortalProperties properties;
    private final ObjectProvider<StringRedisTemplate> redisTemplateProvider;
    private final SecureRandom secureRandom = new SecureRandom();
    private final ConcurrentHashMap<String, LocalTokenEntry> localTokens = new ConcurrentHashMap<>();

    public PortalPreviewTokenService(
            SolidExtPortalProperties properties,
            ObjectProvider<StringRedisTemplate> redisTemplateProvider
    ) {
        this.properties = properties;
        this.redisTemplateProvider = redisTemplateProvider;
    }

    /**
     * 签发 10 分钟高熵只读预览令牌并写入 Redis 或本机降级缓存。
     *
     * @param tenantId       归属租户主键
     * @param siteId         站点主键
     * @param targetType     预览目标类型（{@code HOME} / {@code ENTRY}）
     * @param targetId       预览目标主键（{@code ENTRY} 必填，{@code HOME} 为 {@code null}）
     * @param issuedByUserId 签发操作人用户主键
     * @return 签发结果（包含令牌值与过期时间）
     */
    public IssuedPreviewToken issueToken(
            Long tenantId,
            Long siteId,
            PortalPreviewTargetTypeEnum targetType,
            Long targetId,
            Long issuedByUserId
    ) {
        Duration ttl = resolveTtl();
        byte[] randomBytes = new byte[TOKEN_RANDOM_BYTES];
        secureRandom.nextBytes(randomBytes);
        String token = TOKEN_PREFIX + Base64.getUrlEncoder().withoutPadding().encodeToString(randomBytes);

        long expireAtMillis = System.currentTimeMillis() + ttl.toMillis();
        LocalDateTime expireAt = LocalDateTime.now().plus(ttl);
        PreviewTokenPayload payload = new PreviewTokenPayload(
                tenantId,
                siteId,
                targetType.getCode(),
                targetId,
                issuedByUserId,
                expireAtMillis
        );

        StringRedisTemplate redis = getRedis();
        if (redis != null) {
            try {
                redis.opsForValue().set(REDIS_KEY_PREFIX + token, JsonUtil.toJsonString(payload), ttl);
                return new IssuedPreviewToken(token, expireAt, payload);
            } catch (RuntimeException ex) {
                log.warn("写入门户草稿预览令牌 Redis 失败，降级写入本机短缓存: msg={}", ex.getMessage());
            }
        }

        if (localTokens.size() >= MAX_LOCAL_TOKENS) {
            pruneExpiredLocalTokens();
        }
        localTokens.put(token, new LocalTokenEntry(payload, expireAtMillis));
        return new IssuedPreviewToken(token, expireAt, payload);
    }

    /**
     * 核验草稿预览令牌是否有效且严格匹配指定租户与目标类型/目标主键（有效期内可重复调用）。
     *
     * @param rawToken         原始预览令牌
     * @param expectedTenantId 期望站点租户主键
     * @param expectedType     期望目标类型（{@code HOME} / {@code ENTRY}）
     * @param expectedTargetId 期望目标主键（{@code ENTRY} 时强匹配，{@code HOME} 时忽略）
     * @return 通过核验的令牌载荷
     */
    public PreviewTokenPayload validateToken(
            String rawToken,
            Long expectedTenantId,
            PortalPreviewTargetTypeEnum expectedType,
            Long expectedTargetId
    ) {
        PreviewTokenPayload payload = loadActivePayload(rawToken);
        if (!Objects.equals(payload.tenantId(), expectedTenantId)) {
            throw new BusinessException(ExtPortalResultCode.PORTAL_PREVIEW_TOKEN_INVALID);
        }
        if (expectedType != null && !expectedType.getCode().equals(payload.targetType())) {
            throw new BusinessException(ExtPortalResultCode.PORTAL_PREVIEW_TOKEN_INVALID);
        }
        if (expectedType == PortalPreviewTargetTypeEnum.ENTRY
                && !Objects.equals(payload.targetId(), expectedTargetId)) {
            throw new BusinessException(ExtPortalResultCode.PORTAL_PREVIEW_TOKEN_INVALID);
        }
        return payload;
    }

    /**
     * 为 {@code /portal/bootstrap} 核验预览令牌是否有效且归属当前租户（允许 {@code HOME} 或 {@code ENTRY} 令牌旁路维护态）。
     *
     * @param rawToken         原始预览令牌
     * @param expectedTenantId 期望站点租户主键
     * @return 通过核验的令牌载荷
     */
    public PreviewTokenPayload validateForSiteBootstrap(String rawToken, Long expectedTenantId) {
        return validateToken(rawToken, expectedTenantId, null, null);
    }

    private PreviewTokenPayload loadActivePayload(String rawToken) {
        if (!StringUtils.hasText(rawToken)) {
            throw new BusinessException(ExtPortalResultCode.PORTAL_PREVIEW_TOKEN_INVALID);
        }
        String token = rawToken.trim();
        if (!token.startsWith(TOKEN_PREFIX) || token.length() <= TOKEN_PREFIX.length() + 16) {
            throw new BusinessException(ExtPortalResultCode.PORTAL_PREVIEW_TOKEN_INVALID);
        }

        PreviewTokenPayload payload = null;
        StringRedisTemplate redis = getRedis();
        if (redis != null) {
            try {
                String json = redis.opsForValue().get(REDIS_KEY_PREFIX + token);
                if (StringUtils.hasText(json)) {
                    payload = JsonUtil.parseObject(json, PreviewTokenPayload.class);
                }
            } catch (RuntimeException ex) {
                log.warn("读取门户草稿预览令牌 Redis 失败，尝试回退本机短缓存: msg={}", ex.getMessage());
            }
        }

        if (payload == null) {
            LocalTokenEntry localEntry = localTokens.get(token);
            if (localEntry != null) {
                if (localEntry.expireAtMillis() > System.currentTimeMillis()) {
                    payload = localEntry.payload();
                } else {
                    localTokens.remove(token, localEntry);
                }
            }
        }

        if (payload == null || payload.tenantId() == null || payload.expireAtMillis() <= System.currentTimeMillis()) {
            throw new BusinessException(ExtPortalResultCode.PORTAL_PREVIEW_TOKEN_INVALID);
        }
        return payload;
    }

    private Duration resolveTtl() {
        Duration configured = properties != null ? properties.getPreviewTokenTtl() : null;
        if (configured == null || configured.isZero() || configured.isNegative()) {
            return Duration.ofMinutes(10);
        }
        return configured;
    }

    private void pruneExpiredLocalTokens() {
        long now = System.currentTimeMillis();
        Iterator<Map.Entry<String, LocalTokenEntry>> it = localTokens.entrySet().iterator();
        int removed = 0;
        while (it.hasNext()) {
            if (it.next().getValue().expireAtMillis() <= now) {
                it.remove();
                removed++;
            }
        }
        if (localTokens.size() >= MAX_LOCAL_TOKENS && removed == 0) {
            localTokens.clear();
        }
    }

    private StringRedisTemplate getRedis() {
        return redisTemplateProvider != null ? redisTemplateProvider.getIfAvailable() : null;
    }

    /**
     * 预览令牌载荷快照。
     *
     * @param tenantId       归属租户主键
     * @param siteId         站点主键
     * @param targetType     目标类型（{@code HOME} / {@code ENTRY}）
     * @param targetId       目标主键
     * @param issuedByUserId 签发操作人主键
     * @param expireAtMillis 过期时间戳（毫秒）
     */
    public record PreviewTokenPayload(
            Long tenantId,
            Long siteId,
            String targetType,
            Long targetId,
            Long issuedByUserId,
            long expireAtMillis
    ) {
    }

    /**
     * 签发成功返回对象。
     */
    public record IssuedPreviewToken(
            String token,
            LocalDateTime expireAt,
            PreviewTokenPayload payload
    ) {
    }

    private record LocalTokenEntry(PreviewTokenPayload payload, long expireAtMillis) {
    }
}
