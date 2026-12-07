package io.github.atengk.solid.ext.auth.otp.properties;

import io.github.atengk.solid.ext.auth.otp.enums.OtpChannel;
import lombok.Data;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.InitializingBean;
import org.springframework.boot.context.properties.ConfigurationProperties;

import java.io.Serial;
import java.io.Serializable;

/**
 * 双通道验证码登录扩展（{@code ateng.solid.ext.auth-otp.*}）强类型配置属性与启动期边界约束校验。
 *
 * @author Ateng
 * @since 2026-12-07
 */
@Data
@Slf4j
@ConfigurationProperties(prefix = "ateng.solid.ext.auth-otp")
public class SolidExtAuthOtpProperties implements InitializingBean, Serializable {

    @Serial
    private static final long serialVersionUID = 1L;

    private static final int MIN_CODE_LENGTH = 4;
    private static final int MAX_CODE_LENGTH = 8;
    private static final int MIN_EXPIRE_SECONDS = 60;
    private static final int MAX_EXPIRE_SECONDS = 1800;
    private static final int MIN_COOLDOWN_SECONDS = 10;
    private static final int MAX_COOLDOWN_SECONDS = 600;
    private static final int MIN_VERIFY_ATTEMPTS = 1;
    private static final int MAX_VERIFY_ATTEMPTS = 20;

    /**
     * 扩展总开关（默认 {@code false}）
     */
    private boolean enabled = false;

    /**
     * 随机数字验证码位数（默认 {@code 6}，允许范围 {@code 4 ~ 8}）
     */
    private int codeLength = 6;

    /**
     * 单条验证码有效时长（秒，默认 {@code 300}，允许范围 {@code 60 ~ 1800}）
     */
    private int expireSeconds = 300;

    /**
     * 同一租户、通道与目标的重发冷却时间（秒，默认 {@code 60}，允许范围 {@code 10 ~ 600}）
     */
    private int resendCooldownSeconds = 60;

    /**
     * 单条验证码连续试错上限（达到即冻结本码，默认 {@code 5}，允许范围 {@code 1 ~ 20}）
     */
    private int maxVerifyAttempts = 5;

    /**
     * 是否启用防枚举静默发送（默认 {@code true}：对未绑定或停用账号仍写冷却并返回同口径脱敏响应）
     */
    private boolean hideAccountNotFound = true;

    /**
     * 非生产环境无 Redis 时内存降级存储最大容量（默认 {@code 10000}）
     */
    private int inMemoryMaxEntries = 10000;

    /**
     * 目标与客户端 IP 分级发码配额配置
     */
    private RateLimit rateLimit = new RateLimit();

    /**
     * 短信验证码通道子配置
     */
    private Sms sms = new Sms();

    /**
     * 邮箱验证码通道子配置
     */
    private Email email = new Email();

    /**
     * 启动期自动执行配置范围校验。
     */
    @Override
    public void afterPropertiesSet() {
        validate();
    }

    /**
     * 校验全量数值配置范围与异常开关组合（供启动期与单测复用）。
     */
    public void validate() {
        if (codeLength < MIN_CODE_LENGTH || codeLength > MAX_CODE_LENGTH) {
            throw new IllegalArgumentException(
                    "ateng.solid.ext.auth-otp.code-length 必须介于 4 与 8 之间: " + codeLength
            );
        }
        if (expireSeconds < MIN_EXPIRE_SECONDS || expireSeconds > MAX_EXPIRE_SECONDS) {
            throw new IllegalArgumentException(
                    "ateng.solid.ext.auth-otp.expire-seconds 必须介于 60 与 1800 之间: " + expireSeconds
            );
        }
        if (resendCooldownSeconds < MIN_COOLDOWN_SECONDS || resendCooldownSeconds > MAX_COOLDOWN_SECONDS) {
            throw new IllegalArgumentException(
                    "ateng.solid.ext.auth-otp.resend-cooldown-seconds 必须介于 10 与 600 之间: " + resendCooldownSeconds
            );
        }
        if (maxVerifyAttempts < MIN_VERIFY_ATTEMPTS || maxVerifyAttempts > MAX_VERIFY_ATTEMPTS) {
            throw new IllegalArgumentException(
                    "ateng.solid.ext.auth-otp.max-verify-attempts 必须介于 1 与 20 之间: " + maxVerifyAttempts
            );
        }
        if (inMemoryMaxEntries < 1) {
            throw new IllegalArgumentException(
                    "ateng.solid.ext.auth-otp.in-memory-max-entries 必须大于等于 1: " + inMemoryMaxEntries
            );
        }
        if (!enabled && (sms.isEnabled() || email.isEnabled())) {
            log.warn("检测到 ateng.solid.ext.auth-otp.enabled=false 而子通道开启的配置组合，验证码登录与发码入口保持关闭态");
        }
    }

    /**
     * 判断是否启用至少一个验证码登录子通道（不单独判定总开关）。
     *
     * @return 短信或邮箱任一启用返回 {@code true}
     */
    public boolean isAnyChannelEnabled() {
        return sms.isEnabled() || email.isEnabled();
    }

    /**
     * 判断指定验证码通道是否处于总开关与子开关双重放行状态。
     *
     * @param channel 目标验证码通道
     * @return 总开关与对应子通道均开启时返回 {@code true}
     */
    public boolean isChannelEnabled(OtpChannel channel) {
        if (!enabled || channel == null) {
            return false;
        }
        return switch (channel) {
            case SMS -> sms.isEnabled();
            case EMAIL -> email.isEnabled();
        };
    }

    /**
     * 分级频控配额配置（任意项配置为 {@code <= 0} 表示不限制该维度）。
     */
    @Data
    public static class RateLimit implements Serializable {

        @Serial
        private static final long serialVersionUID = 1L;

        /**
         * 同租户同通道同目标每小时最多发送次数（默认 {@code 5}）
         */
        private int targetPerHour = 5;

        /**
         * 同租户同通道同目标每天最多发送次数（默认 {@code 10}）
         */
        private int targetPerDay = 10;

        /**
         * 单客户端 IP 每小时最多发送次数（默认 {@code 30}，宽松防 NAT 误伤）
         */
        private int ipPerHour = 30;

        /**
         * 单客户端 IP 每天最多发送次数（默认 {@code 100}）
         */
        private int ipPerDay = 100;
    }

    /**
     * 短信验证码通道独立配置。
     */
    @Data
    public static class Sms implements Serializable {

        @Serial
        private static final long serialVersionUID = 1L;

        /**
         * 是否开启短信验证码登录子通道（默认 {@code false}）
         */
        private boolean enabled = false;

        /**
         * 可选指定 {@code ateng-boot-sms} 渠道别名，留空回落 {@code ateng.boot.sms.default-channel}
         */
        private String channel = "";

        /**
         * 短信服务商审核通过的模板编码（生产开启短信时必填）
         */
        private String templateId = "";

        /**
         * 传给短信模板的验证码参数键名（默认 {@code "code"}）
         */
        private String codeParamName = "code";

        /**
         * 可选有效分钟数模板参数键名，非空时传入向上取整分钟数
         */
        private String expireMinutesParamName = "";
    }

    /**
     * 邮箱验证码通道独立配置。
     */
    @Data
    public static class Email implements Serializable {

        @Serial
        private static final long serialVersionUID = 1L;

        /**
         * 是否开启邮箱验证码登录子通道（默认 {@code false}）
         */
        private boolean enabled = false;

        /**
         * 可选指定 {@code ateng-boot-mail} 多账号别名，留空走默认发信账号
         */
        private String account = "";

        /**
         * 验证码邮件主题
         */
        private String subject = "登录验证码";

        /**
         * 邮件正文展示的应用品牌名（渲染阶段强制 HTML 实体转义）
         */
        private String brandName = "Ateng Solid";

        /**
         * 非生产受控本地日志模式开关（生产环境开启将触发 Fail-Fast 阻断启动）
         */
        private boolean devLogOnly = false;
    }
}
