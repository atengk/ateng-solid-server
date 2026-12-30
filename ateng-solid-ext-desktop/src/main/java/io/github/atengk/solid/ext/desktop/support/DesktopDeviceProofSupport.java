package io.github.atengk.solid.ext.desktop.support;

import io.github.atengk.boot.web.idempotent.store.InMemoryIdempotentKeyStore;
import io.github.atengk.solid.ext.desktop.enums.DesktopProofAction;
import io.github.atengk.solid.ext.desktop.properties.SolidExtDesktopProperties;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.DisposableBean;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.util.StringUtils;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.time.Clock;
import java.time.Duration;
import java.util.Base64;
import java.util.concurrent.TimeUnit;
import java.util.regex.Pattern;

/**
 * 桌面终端匿名防伪凭据签发、动作前缀 HMAC-SHA256 恒定时间验签、时间窗校核与一次性 {@code nonce} 防重放协调器（零 Servlet 依赖）。
 * <p>
 * 集群模式优先使用 {@link StringRedisTemplate} 原子 {@code SETNX}（存储异常按 Fail-Closed 拒绝）；
 * 未装配 Redis 的离线单机或测试环境自动退化为有界 {@link InMemoryIdempotentKeyStore} 防内存溢出。
 * </p>
 *
 * @author Ateng
 * @since 2026-12-30
 */
@Slf4j
public class DesktopDeviceProofSupport implements DisposableBean {

    private static final String HMAC_ALGORITHM = "HmacSHA256";
    private static final int SECRET_BYTES = 32;
    private static final String NONCE_KEY_PREFIX = "solid:ext:desktop:proof:nonce:";
    private static final Pattern NONCE_PATTERN = Pattern.compile("^[a-zA-Z0-9._:-]{16,64}$");

    private final SolidExtDesktopProperties properties;
    private final ObjectProvider<StringRedisTemplate> stringRedisTemplateProvider;
    private final Clock clock;
    private final SecureRandom secureRandom = new SecureRandom();
    private final InMemoryIdempotentKeyStore fallbackNonceStore =
            new InMemoryIdempotentKeyStore(50_000, Duration.ofMinutes(15));

    public DesktopDeviceProofSupport(
            SolidExtDesktopProperties properties,
            ObjectProvider<StringRedisTemplate> stringRedisTemplateProvider
    ) {
        this(properties, stringRedisTemplateProvider, Clock.systemUTC());
    }

    DesktopDeviceProofSupport(
            SolidExtDesktopProperties properties,
            ObjectProvider<StringRedisTemplate> stringRedisTemplateProvider,
            Clock clock
    ) {
        this.properties = properties;
        this.stringRedisTemplateProvider = stringRedisTemplateProvider;
        this.clock = clock != null ? clock : Clock.systemUTC();
    }

    /**
     * 生成 32 字节密码学高熵对称密钥（Base64URL 无填充，43 字符）。
     *
     * @return 明文防伪对称密钥
     */
    public String generateDeviceSecret() {
        byte[] bytes = new byte[SECRET_BYTES];
        secureRandom.nextBytes(bytes);
        return Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);
    }

    /**
     * 校验一次性随机串 {@code nonce} 格式是否符合 16~64 位安全字符规范。
     *
     * @param nonce 客户端提交的随机串
     * @return 合规返回 {@code true}
     */
    public boolean isValidNonceFormat(String nonce) {
        return StringUtils.hasText(nonce) && NONCE_PATTERN.matcher(nonce.trim()).matches();
    }

    /**
     * 校验请求签发时间戳（Epoch 秒）是否落在允许的时钟偏移窗（默认 {@code ±300s}）内。
     *
     * @param timestampEpochSeconds 客户端签发秒级时间戳
     * @return 在合法时间窗内返回 {@code true}
     */
    public boolean isTimestampWithinSkew(Long timestampEpochSeconds) {
        if (timestampEpochSeconds == null || timestampEpochSeconds <= 0L) {
            return false;
        }
        Duration skew = properties != null && properties.getProofMaxSkew() != null
                ? properties.getProofMaxSkew()
                : Duration.ofSeconds(300);
        long maxSkewSeconds = Math.max(1L, skew.getSeconds());
        long nowSeconds = clock.instant().getEpochSecond();
        return Math.abs(nowSeconds - timestampEpochSeconds) <= maxSkewSeconds;
    }

    /**
     * 构造带动作前缀的规范化 HMAC-SHA256 签名原文，防止 {@code WIPE_CHECK} 与 {@code WIPE_ACK} 跨端点重放。
     *
     * @param action         动作前缀枚举
     * @param deviceRecordId 终端台账主键
     * @param deviceId       终端指纹标识
     * @param timestamp      秒级时间戳
     * @param nonce          一次性随机串
     * @return 规范化多行签名原文
     */
    public static String buildSigningPayload(
            DesktopProofAction action,
            Long deviceRecordId,
            String deviceId,
            long timestamp,
            String nonce
    ) {
        return action.getCode() + "\n"
                + deviceRecordId + "\n"
                + deviceId + "\n"
                + timestamp + "\n"
                + nonce;
    }

    /**
     * 计算带动作前缀防伪签名的 Base64 摘要（供服务端核验与客户端/测试对照）。
     *
     * @param deviceSecret   32 字节防伪对称密钥
     * @param action         动作前缀枚举
     * @param deviceRecordId 终端台账主键
     * @param deviceId       终端指纹标识
     * @param timestamp      秒级时间戳
     * @param nonce          一次性随机串
     * @return Base64 编码的 HMAC-SHA256 签名
     */
    public static String computeSignature(
            String deviceSecret,
            DesktopProofAction action,
            Long deviceRecordId,
            String deviceId,
            long timestamp,
            String nonce
    ) {
        String payload = buildSigningPayload(action, deviceRecordId, deviceId, timestamp, nonce);
        byte[] macBytes = hmacSha256(deviceSecret, payload);
        return Base64.getEncoder().encodeToString(macBytes);
    }

    /**
     * 以恒定时间（{@link MessageDigest#isEqual}）比对客户端提交的防伪 HMAC-SHA256 签名，防时序侧信道泄露。
     *
     * @param deviceSecret      服务端解密后的防伪对称密钥
     * @param action            当前端点动作前缀
     * @param deviceRecordId    终端台账主键
     * @param deviceId          终端指纹标识
     * @param timestamp         秒级时间戳
     * @param nonce             一次性随机串
     * @param providedSignature 客户端提交的 Base64 签名
     * @return 验签通过返回 {@code true}
     */
    public boolean verifySignature(
            String deviceSecret,
            DesktopProofAction action,
            Long deviceRecordId,
            String deviceId,
            long timestamp,
            String nonce,
            String providedSignature
    ) {
        if (!StringUtils.hasText(deviceSecret) || !StringUtils.hasText(providedSignature)
                || action == null || deviceRecordId == null || !StringUtils.hasText(deviceId)
                || !StringUtils.hasText(nonce)) {
            return false;
        }
        byte[] providedBytes;
        try {
            providedBytes = Base64.getDecoder().decode(providedSignature.trim());
        } catch (IllegalArgumentException ex) {
            return false;
        }
        String payload = buildSigningPayload(action, deviceRecordId, deviceId, timestamp, nonce);
        byte[] expectedBytes = hmacSha256(deviceSecret, payload);
        return MessageDigest.isEqual(expectedBytes, providedBytes);
    }

    /**
     * 原子抢占一次性 {@code nonce}（Strict Fail-Closed：重放或 Redis 异常一律返回 {@code false}）。
     *
     * @param deviceRecordId 终端台账主键
     * @param nonce          一次性随机串
     * @return 首次抢占成功返回 {@code true}，重复重放或存储故障返回 {@code false}
     */
    public boolean tryConsumeNonce(Long deviceRecordId, String nonce) {
        if (deviceRecordId == null || !isValidNonceFormat(nonce)) {
            return false;
        }
        Duration ttl = properties != null && properties.getProofNonceTtl() != null
                ? properties.getProofNonceTtl()
                : Duration.ofMinutes(10);
        long ttlSeconds = Math.max(60L, ttl.getSeconds());
        String key = NONCE_KEY_PREFIX + deviceRecordId + ":" + nonce.trim();

        StringRedisTemplate redisTemplate = stringRedisTemplateProvider != null
                ? stringRedisTemplateProvider.getIfAvailable()
                : null;
        if (redisTemplate != null) {
            try {
                Boolean acquired = redisTemplate.opsForValue().setIfAbsent(key, "1", Duration.ofSeconds(ttlSeconds));
                return Boolean.TRUE.equals(acquired);
            } catch (RuntimeException ex) {
                log.error(
                        "桌面防伪擦除 Nonce Redis 原子抢占异常，已按 Fail-Closed 拒绝: deviceRecordId={}, error={}",
                        deviceRecordId,
                        ex.getMessage()
                );
                return false;
            }
        }
        try {
            return fallbackNonceStore.tryLock(key, ttlSeconds, TimeUnit.SECONDS);
        } catch (RuntimeException ex) {
            log.error(
                    "桌面防伪擦除本地 Nonce 存储异常，已按 Fail-Closed 拒绝: deviceRecordId={}, error={}",
                    deviceRecordId,
                    ex.getMessage()
            );
            return false;
        }
    }

    @Override
    public void destroy() {
        fallbackNonceStore.destroy();
    }

    private static byte[] hmacSha256(String secret, String payload) {
        try {
            Mac mac = Mac.getInstance(HMAC_ALGORITHM);
            mac.init(new SecretKeySpec(secret.getBytes(StandardCharsets.UTF_8), HMAC_ALGORITHM));
            return mac.doFinal(payload.getBytes(StandardCharsets.UTF_8));
        } catch (GeneralSecurityException ex) {
            throw new IllegalStateException("初始化 HMAC-SHA256 签名器失败", ex);
        }
    }
}
