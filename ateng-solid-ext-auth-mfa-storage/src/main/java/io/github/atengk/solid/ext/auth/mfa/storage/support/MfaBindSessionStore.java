package io.github.atengk.solid.ext.auth.mfa.storage.support;

import io.github.atengk.boot.satoken.model.ChallengeFailureResult;
import io.github.atengk.boot.satoken.model.ChallengeTokenSnapshot;
import io.github.atengk.boot.satoken.util.ChallengeTokenHelper;
import io.github.atengk.solid.ext.auth.mfa.api.properties.SolidExtAuthMfaProperties;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;
import lombok.ToString;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.data.redis.core.StringRedisTemplate;

import java.io.Serial;
import java.io.Serializable;
import java.time.Duration;

/**
 * 个人中心一次性 TOTP 绑定会话存储（直接复用底座 {@link ChallengeTokenHelper}）。
 * <p>
 * 仅在初始化扫码阶段暂存尚未激活的临时 TOTP 密钥与固化参数，确认扫码后才原子销毁并加密落库，
 * 严禁向数据库提前写入半绑定状态记录。
 * </p>
 *
 * @author Ateng
 * @since 2026-12-11
 */
public class MfaBindSessionStore {

    private static final String KEY_PREFIX = "solid:ext:auth-mfa:bind:";

    private final ChallengeTokenHelper challengeTokenHelper;

    /**
     * 构造绑定会话存储。
     *
     * @param redisTemplateProvider Redis 字符串模板可选提供者
     * @param mfaProperties         MFA 扩展配置属性
     */
    public MfaBindSessionStore(
            ObjectProvider<StringRedisTemplate> redisTemplateProvider,
            SolidExtAuthMfaProperties mfaProperties
    ) {
        int maxEntries = mfaProperties != null && mfaProperties.getInMemoryMaxEntries() > 0
                ? mfaProperties.getInMemoryMaxEntries()
                : 10_000;
        this.challengeTokenHelper = new ChallengeTokenHelper(redisTemplateProvider, KEY_PREFIX, maxEntries);
    }

    /**
     * 签发一条一次性 TOTP 绑定确认会话令牌。
     *
     * @param payload     待确认绑定载荷
     * @param maxAttempts 最大允许试错次数
     * @param ttl         会话有效期
     * @return 高熵随机绑定令牌
     */
    public String create(MfaBindSessionPayload payload, int maxAttempts, Duration ttl) {
        return challengeTokenHelper.create(payload, maxAttempts, ttl);
    }

    /**
     * 只读探查当前绑定会话状态快照。
     *
     * @param bindToken 绑定会话令牌
     * @return 快照对象；令牌为空、不存在或已过期时返回 {@code null}
     */
    public ChallengeTokenSnapshot<MfaBindSessionPayload> inspect(String bindToken) {
        if (bindToken == null || bindToken.isBlank()) {
            return null;
        }
        try {
            return challengeTokenHelper.inspect(bindToken, MfaBindSessionPayload.class);
        } catch (IllegalArgumentException ex) {
            return null;
        }
    }

    /**
     * 原子累加一次绑定试错计数，达到上限时同事务自毁令牌。
     *
     * @param bindToken 绑定会话令牌
     * @return 失败处理原子结果
     */
    public ChallengeFailureResult recordFailureAndConsumeIfExhausted(String bindToken) {
        if (bindToken == null || bindToken.isBlank()) {
            return ChallengeFailureResult.notFound();
        }
        try {
            return challengeTokenHelper.recordFailureAndConsumeIfExhausted(bindToken);
        } catch (IllegalArgumentException ex) {
            return ChallengeFailureResult.notFound();
        }
    }

    /**
     * 当绑定令牌有效时原子消费并销毁。
     *
     * @param bindToken 绑定会话令牌
     * @return 消费成功后的快照；已被消费、过期或自毁时返回 {@code null}
     */
    public ChallengeTokenSnapshot<MfaBindSessionPayload> consumeSnapshotIfValid(String bindToken) {
        if (bindToken == null || bindToken.isBlank()) {
            return null;
        }
        try {
            return challengeTokenHelper.consumeSnapshotIfValid(bindToken, MfaBindSessionPayload.class);
        } catch (IllegalArgumentException ex) {
            return null;
        }
    }

    /**
     * 个人中心临时 TOTP 绑定会话载荷（仅存服务端存储区，绝不以明文方式入库未激活行）。
     */
    @Data
    @Builder
    @NoArgsConstructor
    @AllArgsConstructor
    @ToString(exclude = "totpSecret")
    public static class MfaBindSessionPayload implements Serializable {

        @Serial
        private static final long serialVersionUID = 1L;

        /**
         * 归属租户主键
         */
        private Long tenantId;

        /**
         * 所属用户主键
         */
        private Long userId;

        /**
         * 未激活的临时 Base32 TOTP 密钥（严禁日志打印）
         */
        private String totpSecret;

        /**
         * 固化摘要算法
         */
        private String totpAlgorithm;

        /**
         * 固化动态口令位数
         */
        private int totpDigits;

        /**
         * 固化时间步长（秒）
         */
        private int totpPeriod;
    }
}
