package io.github.atengk.solid.ext.auth.mfa.auth.store;

import io.github.atengk.boot.core.exception.BusinessException;
import io.github.atengk.boot.core.util.JsonUtil;
import io.github.atengk.boot.satoken.model.ChallengeFailureResult;
import io.github.atengk.boot.satoken.model.ChallengeTokenSnapshot;
import io.github.atengk.boot.satoken.util.ChallengeTokenHelper;
import io.github.atengk.solid.ext.auth.mfa.api.properties.SolidExtAuthMfaProperties;
import io.github.atengk.solid.ext.auth.mfa.api.result.ExtAuthMfaResultCode;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.util.StringUtils;

import java.time.Duration;
import java.util.Iterator;
import java.util.Map;
import java.util.Objects;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Supplier;

/**
 * 二阶段 MFA 认证挑战令牌与强制首绑暂存密钥存储（包装底座 {@link ChallengeTokenHelper}）。
 * <p>
 * 对 {@code SETUP} 阶段使用关联子键 {@code solid:ext:auth-mfa:setup-secret:<challengeToken>} 幂等读写暂存开户密钥，
 * 确保同一挑战令牌重复初始化扫码时返回一致密钥与二维码 URI，并在挑战消费或试错自毁时同步清理关联子键；
 * Redis 开启期间遇异常严格 Fail-Closed 拒止放行，绝不静默降级至本地内存。
 * </p>
 *
 * @author Ateng
 * @since 2026-12-11
 */
public class MfaChallengeStore {

    private static final String CHALLENGE_KEY_PREFIX = "solid:ext:auth-mfa:challenge:";
    private static final String SETUP_SECRET_KEY_PREFIX = "solid:ext:auth-mfa:setup-secret:";

    private final ChallengeTokenHelper challengeTokenHelper;
    private final ObjectProvider<StringRedisTemplate> redisTemplateProvider;
    private final int maxLocalEntries;
    private final ConcurrentHashMap<String, LocalSecretEntry> localSetupSecrets = new ConcurrentHashMap<>();

    /**
     * 构造二阶段挑战存储。
     *
     * @param redisTemplateProvider Redis 字符串模板可选提供者
     * @param mfaProperties         MFA 扩展配置属性
     */
    public MfaChallengeStore(
            ObjectProvider<StringRedisTemplate> redisTemplateProvider,
            SolidExtAuthMfaProperties mfaProperties
    ) {
        this.maxLocalEntries = mfaProperties != null && mfaProperties.getInMemoryMaxEntries() > 0
                ? mfaProperties.getInMemoryMaxEntries()
                : 10_000;
        this.redisTemplateProvider = redisTemplateProvider;
        this.challengeTokenHelper = new ChallengeTokenHelper(
                redisTemplateProvider,
                CHALLENGE_KEY_PREFIX,
                this.maxLocalEntries
        );
    }

    /**
     * 签发高熵随机二阶段 MFA 挑战令牌。
     *
     * @param payload     挑战载荷
     * @param maxAttempts 最大允许试错次数
     * @param ttl         挑战有效时长
     * @return 随机挑战令牌
     */
    public String createChallenge(MfaChallengePayload payload, int maxAttempts, Duration ttl) {
        return challengeTokenHelper.create(payload, maxAttempts, ttl);
    }

    /**
     * 只读探查当前挑战令牌状态快照（不消费令牌且不累进失败计数）。
     *
     * @param challengeToken 挑战令牌
     * @return 快照对象；令牌为空、不存在、已过期或已自毁时返回 {@code null}
     */
    public ChallengeTokenSnapshot<MfaChallengePayload> inspect(String challengeToken) {
        if (!StringUtils.hasText(challengeToken)) {
            return null;
        }
        try {
            return challengeTokenHelper.inspect(challengeToken.trim(), MfaChallengePayload.class);
        } catch (IllegalArgumentException ex) {
            return null;
        }
    }

    /**
     * 原子记录一次二阶段验证失败；若达到最大试错次数自毁则同步清除首绑暂存密钥。
     *
     * @param challengeToken 挑战令牌
     * @return 失败处理原子结果
     */
    public ChallengeFailureResult recordFailureAndConsumeIfExhausted(String challengeToken) {
        if (!StringUtils.hasText(challengeToken)) {
            return ChallengeFailureResult.notFound();
        }
        String normalizedToken = challengeToken.trim();
        ChallengeFailureResult result;
        try {
            result = challengeTokenHelper.recordFailureAndConsumeIfExhausted(normalizedToken);
        } catch (IllegalArgumentException ex) {
            return ChallengeFailureResult.notFound();
        }
        if (result.isExhausted() || result.isNotFoundOrExpired()) {
            deleteSetupSecret(normalizedToken);
        }
        return result;
    }

    /**
     * 当挑战令牌有效时原子消费并销毁，同时删除关联的首绑暂存密钥。
     *
     * @param challengeToken 挑战令牌
     * @return 消费后的快照；若令牌不存在、过期或已被并发抢先消费返回 {@code null}
     */
    public ChallengeTokenSnapshot<MfaChallengePayload> consumeSnapshotIfValid(String challengeToken) {
        if (!StringUtils.hasText(challengeToken)) {
            return null;
        }
        String normalizedToken = challengeToken.trim();
        ChallengeTokenSnapshot<MfaChallengePayload> snapshot;
        try {
            snapshot = challengeTokenHelper.consumeSnapshotIfValid(normalizedToken, MfaChallengePayload.class);
        } catch (IllegalArgumentException ex) {
            return null;
        }
        if (snapshot != null) {
            deleteSetupSecret(normalizedToken);
        }
        return snapshot;
    }

    /**
     * 按同一 {@code SETUP} 挑战令牌幂等获取或初始化暂存开户密钥（并发下保证仅写入并回放首份密钥）。
     *
     * @param challengeToken      挑战令牌
     * @param remainingTtlSeconds 当前挑战剩余有效秒数
     * @param secretSupplier      首次缺失密钥时的创建回调
     * @return 一致的开户密钥载体
     */
    public MfaSetupSecretPayload getOrCreateSetupSecret(
            String challengeToken,
            long remainingTtlSeconds,
            Supplier<MfaSetupSecretPayload> secretSupplier
    ) {
        Objects.requireNonNull(secretSupplier, "secretSupplier 不能为空");
        String normalizedToken = requireNormalizedToken(challengeToken);
        long safeTtlSeconds = Math.max(remainingTtlSeconds, 1L);
        StringRedisTemplate redis = resolveRedisTemplate();
        if (redis != null) {
            String key = buildSetupSecretKey(normalizedToken);
            try {
                String existingJson = redis.opsForValue().get(key);
                if (StringUtils.hasText(existingJson)) {
                    MfaSetupSecretPayload parsed = JsonUtil.parseObject(existingJson, MfaSetupSecretPayload.class);
                    if (parsed != null) {
                        return parsed;
                    }
                }
                MfaSetupSecretPayload created = Objects.requireNonNull(secretSupplier.get(), "暂存开户密钥不能为空");
                String createdJson = JsonUtil.toJsonString(created);
                Boolean inserted = redis.opsForValue().setIfAbsent(key, createdJson, Duration.ofSeconds(safeTtlSeconds));
                if (Boolean.TRUE.equals(inserted)) {
                    return created;
                }
                // 并发初始化败北时回读首写方落盘的密钥，保证多次刷新扫码高度幂等
                String winnerJson = redis.opsForValue().get(key);
                if (StringUtils.hasText(winnerJson)) {
                    MfaSetupSecretPayload winner = JsonUtil.parseObject(winnerJson, MfaSetupSecretPayload.class);
                    if (winner != null) {
                        return winner;
                    }
                }
                return created;
            } catch (Exception ex) {
                throw new BusinessException(ExtAuthMfaResultCode.MFA_CHALLENGE_INVALID, "MFA 挑战暂存存储异常，请重新登录", ex);
            }
        }

        long now = System.currentTimeMillis();
        evictExpiredLocalSecrets(now);
        long expireAtMillis = now + safeTtlSeconds * 1000L;
        LocalSecretEntry entry = localSetupSecrets.compute(normalizedToken, (k, existing) -> {
            if (existing != null && existing.expireAtMillis > now && existing.payload != null) {
                return existing;
            }
            MfaSetupSecretPayload created = Objects.requireNonNull(secretSupplier.get(), "暂存开户密钥不能为空");
            return new LocalSecretEntry(created, expireAtMillis);
        });
        return entry.payload;
    }

    /**
     * 只读读取 {@code SETUP} 挑战令牌对应的暂存开户密钥。
     *
     * @param challengeToken 挑战令牌
     * @return 暂存密钥载体；尚未初始化或已过期时返回 {@code null}
     */
    public MfaSetupSecretPayload getSetupSecret(String challengeToken) {
        if (!StringUtils.hasText(challengeToken)) {
            return null;
        }
        String normalizedToken = challengeToken.trim();
        StringRedisTemplate redis = resolveRedisTemplate();
        if (redis != null) {
            try {
                String json = redis.opsForValue().get(buildSetupSecretKey(normalizedToken));
                return StringUtils.hasText(json) ? JsonUtil.parseObject(json, MfaSetupSecretPayload.class) : null;
            } catch (Exception ex) {
                throw new BusinessException(ExtAuthMfaResultCode.MFA_CHALLENGE_INVALID, "MFA 挑战暂存存储异常，请重新登录", ex);
            }
        }

        long now = System.currentTimeMillis();
        LocalSecretEntry entry = localSetupSecrets.get(normalizedToken);
        if (entry == null) {
            return null;
        }
        if (entry.expireAtMillis <= now) {
            localSetupSecrets.remove(normalizedToken, entry);
            return null;
        }
        return entry.payload;
    }

    /**
     * 清理指定挑战令牌关联的首绑暂存开户密钥。
     *
     * @param challengeToken 挑战令牌
     */
    public void deleteSetupSecret(String challengeToken) {
        if (!StringUtils.hasText(challengeToken)) {
            return;
        }
        String normalizedToken = challengeToken.trim();
        localSetupSecrets.remove(normalizedToken);
        StringRedisTemplate redis = resolveRedisTemplate();
        if (redis != null) {
            try {
                redis.delete(buildSetupSecretKey(normalizedToken));
            } catch (Exception ignored) {
                // 主挑战消费或自毁已完成，子键清理异常允许依赖 TTL 自然过期
            }
        }
    }

    private StringRedisTemplate resolveRedisTemplate() {
        return redisTemplateProvider != null ? redisTemplateProvider.getIfAvailable() : null;
    }

    private static String buildSetupSecretKey(String challengeToken) {
        return SETUP_SECRET_KEY_PREFIX + challengeToken;
    }

    private static String requireNormalizedToken(String challengeToken) {
        if (!StringUtils.hasText(challengeToken)) {
            throw new BusinessException(ExtAuthMfaResultCode.MFA_CHALLENGE_INVALID);
        }
        return challengeToken.trim();
    }

    private void evictExpiredLocalSecrets(long now) {
        if (localSetupSecrets.size() < maxLocalEntries) {
            return;
        }
        Iterator<Map.Entry<String, LocalSecretEntry>> it = localSetupSecrets.entrySet().iterator();
        while (it.hasNext()) {
            Map.Entry<String, LocalSecretEntry> entry = it.next();
            if (entry.getValue().expireAtMillis <= now) {
                it.remove();
            }
        }
    }

    private record LocalSecretEntry(MfaSetupSecretPayload payload, long expireAtMillis) {
    }
}
