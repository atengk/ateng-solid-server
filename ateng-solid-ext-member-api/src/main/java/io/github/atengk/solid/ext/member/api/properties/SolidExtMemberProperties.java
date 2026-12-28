package io.github.atengk.solid.ext.member.api.properties;

import lombok.Data;
import org.springframework.beans.factory.InitializingBean;
import org.springframework.boot.context.properties.ConfigurationProperties;

import java.time.Duration;

/**
 * C 端会员底座（{@code ext-member}）强类型配置属性。
 *
 * @author Ateng
 * @since 2026-12-24
 */
@Data
@ConfigurationProperties(prefix = "ateng.solid.ext.member")
public class SolidExtMemberProperties implements InitializingBean {

    /**
     * 默认会员头像文件字节上限（2MB）
     */
    public static final long DEFAULT_AVATAR_MAX_SIZE_BYTES = 2L * 1024 * 1024;

    /**
     * 扩展总开关（关闭时不挂载端点、迁移、监听器与微信客户端装配）
     */
    private boolean enabled = false;

    /**
     * 非生产环境模拟登录开关
     */
    private boolean mockLoginEnabled = false;

    /**
     * 生产环境模拟登录熔断开关（生产环境必须永久保持 {@code false}）
     */
    private boolean allowMockInProd = false;

    /**
     * 是否开放匿名租户门店列表查询接口 {@code GET /app/auth/tenants}（默认关闭防 SaaS 客户枚举）
     */
    private boolean allowPublicTenantList = false;

    /**
     * C 端 {@code satoken-app} 令牌绝对有效期，默认 7 天
     */
    private Duration tokenTimeout = Duration.ofDays(7);

    /**
     * C 端令牌静默冻结时间；默认 {@code -1s} 表示永不因静默冻结（跨网关生效依赖 {@code sa-token.dynamic-active-timeout=true}）
     */
    private Duration activeTimeout = Duration.ofSeconds(-1);

    /**
     * C 端短信验证码登录与绑号通道配置
     */
    private Sms sms = new Sms();

    /**
     * C 端会员头像上传配置
     */
    private Avatar avatar = new Avatar();

    /**
     * 纯三方未绑手机会员注销近期重认证窗口，默认 15 分钟
     */
    private Duration accountDeleteReauthWindow = Duration.ofMinutes(15);

    /**
     * 仅供非生产联调/E2E 使用的微信开放平台基址覆写（生产环境强熔断禁止配置）
     */
    private String wechatOpenBaseUrl = "";

    /**
     * 仅供非生产联调/E2E 使用的 Sign in with Apple 端点覆写配置（生产环境强熔断禁止非默认端点与明文 HTTP）
     */
    private Apple apple = new Apple();

    /**
     * 返回用于 Sa-Token {@code timeout} 参数的秒数（须为正整数）。
     *
     * @return 令牌绝对有效秒数
     */
    public long resolveTokenTimeoutSeconds() {
        return tokenTimeout == null ? Duration.ofDays(7).toSeconds() : tokenTimeout.toSeconds();
    }

    /**
     * 返回用于 Sa-Token {@code activeTimeout} 参数的秒数；为空或负值时统一归一化为 {@code -1}（永不冻结）。
     *
     * @return 令牌静默冻结秒数或 {@code -1}
     */
    public long resolveActiveTimeoutSeconds() {
        if (activeTimeout == null || activeTimeout.isNegative()) {
            return -1L;
        }
        return activeTimeout.toSeconds();
    }

    @Override
    public void afterPropertiesSet() {
        if (tokenTimeout == null || tokenTimeout.isZero() || tokenTimeout.isNegative()) {
            throw new IllegalArgumentException("ateng.solid.ext.member.token-timeout 必须为正数时长");
        }
        if (activeTimeout != null && !activeTimeout.isNegative() && activeTimeout.isZero()) {
            throw new IllegalArgumentException("ateng.solid.ext.member.active-timeout 必须为负值（如 -1s）或正数时长");
        }
        if (sms == null) {
            throw new IllegalArgumentException("ateng.solid.ext.member.sms 配置块不能为空");
        }
        sms.validate();
        if (avatar == null || avatar.getMaxSizeBytes() <= 0) {
            throw new IllegalArgumentException("ateng.solid.ext.member.avatar.max-size-bytes 必须大于 0");
        }
        if (accountDeleteReauthWindow == null
                || accountDeleteReauthWindow.isZero()
                || accountDeleteReauthWindow.isNegative()) {
            throw new IllegalArgumentException("ateng.solid.ext.member.account-delete-reauth-window 必须为正数时长");
        }
        if (apple == null) {
            throw new IllegalArgumentException("ateng.solid.ext.member.apple 配置块不能为空");
        }
    }

    /**
     * C 端短信验证码发送与核销配置。
     */
    @Data
    public static class Sms {

        /**
         * 短信验证码登录与绑号通道开关
         */
        private boolean enabled = false;

        /**
         * 指定 {@code ateng-boot-sms} 渠道别名；留空回落底座默认渠道
         */
        private String channel = "";

        /**
         * 短信平台模板编码
         */
        private String templateId = "";

        /**
         * 模板验证码参数名
         */
        private String codeParamName = "code";

        /**
         * 可选模板过期分钟数参数名；留空不传递
         */
        private String expireMinutesParamName = "";

        /**
         * 随机数字验证码位数（4~8 位）
         */
        private int codeLength = 6;

        /**
         * 验证码有效秒数
         */
        private int expireSeconds = 300;

        /**
         * 同号同场景重发冷却秒数
         */
        private int resendCooldownSeconds = 60;

        /**
         * 单码最大允许试错次数
         */
        private int maxVerifyAttempts = 5;

        /**
         * 仅非生产环境允许本地日志模拟发信（生产环境开启将触发 Fail-Fast 启动阻断）
         */
        private boolean devLogOnly = false;

        /**
         * 无 Redis 环境降级至有界内存实现时的最大缓存条目容量
         */
        private int inMemoryMaxEntries = 10_000;

        /**
         * 短信发码分级防刷频控配置
         */
        private RateLimit rateLimit = new RateLimit();

        void validate() {
            if (codeLength < 4 || codeLength > 8) {
                throw new IllegalArgumentException("ateng.solid.ext.member.sms.code-length 必须在 4 到 8 之间");
            }
            if (expireSeconds <= 0) {
                throw new IllegalArgumentException("ateng.solid.ext.member.sms.expire-seconds 必须大于 0");
            }
            if (resendCooldownSeconds < 0) {
                throw new IllegalArgumentException("ateng.solid.ext.member.sms.resend-cooldown-seconds 不能为负数");
            }
            if (maxVerifyAttempts < 1) {
                throw new IllegalArgumentException("ateng.solid.ext.member.sms.max-verify-attempts 必须大于等于 1");
            }
            if (inMemoryMaxEntries < 100) {
                throw new IllegalArgumentException("ateng.solid.ext.member.sms.in-memory-max-entries 必须大于等于 100");
            }
            if (rateLimit == null) {
                throw new IllegalArgumentException("ateng.solid.ext.member.sms.rate-limit 配置块不能为空");
            }
            rateLimit.validate();
        }
    }

    /**
     * 短信验证码手机号与来源 IP 分级防刷频控配置（默认水位对齐 {@code ext-auth-otp}）。
     */
    @Data
    public static class RateLimit {

        /**
         * 单手机号每小时发送上限
         */
        private int phoneHourlyLimit = 5;

        /**
         * 单手机号每日发送上限
         */
        private int phoneDailyLimit = 10;

        /**
         * 单来源 IP 每小时发送上限
         */
        private int ipHourlyLimit = 30;

        /**
         * 单来源 IP 每日发送上限
         */
        private int ipDailyLimit = 100;

        void validate() {
            if (phoneHourlyLimit < 1 || phoneDailyLimit < 1 || ipHourlyLimit < 1 || ipDailyLimit < 1) {
                throw new IllegalArgumentException("ateng.solid.ext.member.sms.rate-limit 各项配额上限必须大于等于 1");
            }
            if (phoneDailyLimit < phoneHourlyLimit) {
                throw new IllegalArgumentException("ateng.solid.ext.member.sms.rate-limit.phone-daily-limit 不能小于 phone-hourly-limit");
            }
            if (ipDailyLimit < ipHourlyLimit) {
                throw new IllegalArgumentException("ateng.solid.ext.member.sms.rate-limit.ip-daily-limit 不能小于 ip-hourly-limit");
            }
        }
    }

    /**
     * C 端会员头像上传校验配置。
     */
    @Data
    public static class Avatar {

        /**
         * 单个头像文件最大字节数，默认 2MB（2097152 字节）
         */
        private long maxSizeBytes = DEFAULT_AVATAR_MAX_SIZE_BYTES;
    }

    /**
     * 仅供非生产联调与 E2E 使用的 Sign in with Apple 协议端点覆写配置。
     */
    @Data
    public static class Apple {

        /**
         * 可选 Issuer URI 覆写（留空回退 Apple 官方默认值）
         */
        private String issuerUri = "";

        /**
         * 可选 JWKS URI 覆写（留空回退 Apple 官方默认值）
         */
        private String jwksUri = "";

        /**
         * 可选 Token URI 覆写（留空回退 Apple 官方默认值）
         */
        private String tokenUri = "";

        /**
         * 可选 Revocation URI 覆写（留空回退 Apple 官方默认值）
         */
        private String revocationUri = "";

        /**
         * 非生产环境是否允许明文 HTTP 端点（生产环境必须保持 {@code false}）
         */
        private boolean allowInsecureHttp = false;
    }
}
