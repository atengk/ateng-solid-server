package io.github.atengk.solid.auth.properties;

import lombok.Data;
import lombok.ToString;
import org.springframework.beans.factory.InitializingBean;
import org.springframework.boot.context.properties.ConfigurationProperties;

import java.time.Duration;

/**
 * 管理端认证策略、桌面独立长会话与在线会话句柄加密配置属性（前缀：{@code ateng.solid.auth}）。
 *
 * @author Ateng
 * @since 2026-11-25
 */
@Data
@ToString(exclude = "sessionHandleSecret")
@ConfigurationProperties(prefix = "ateng.solid.auth")
public class SolidAuthProperties implements InitializingBean {

    /**
     * 桌面工作台默认绝对会话有效期（7 天）
     */
    public static final Duration DEFAULT_DESKTOP_SESSION_TIMEOUT = Duration.ofDays(7);

    /**
     * 桌面工作台默认活跃续签超时时间（24 小时）
     */
    public static final Duration DEFAULT_DESKTOP_SESSION_ACTIVE_TIMEOUT = Duration.ofHours(24);

    /**
     * 是否在管理端登录入口强制启用图形验证码校验；默认 {@code true}
     */
    private boolean captchaEnabled = true;

    /**
     * 在线会话不透明句柄 AES-256-GCM 签名加密密钥；单机环境留空将自动生成进程内 32 字节随机密钥并告警，集群部署须配置统一密钥
     */
    private String sessionHandleSecret = "";

    /**
     * 桌面工作台（{@code X-Client-Device: DESKTOP}）独立绝对会话有效期，默认 {@code 7d}，必须为正数时长
     */
    private Duration desktopSessionTimeout = DEFAULT_DESKTOP_SESSION_TIMEOUT;

    /**
     * 桌面工作台（{@code X-Client-Device: DESKTOP}）独立活跃续签超时时间，默认 {@code 24h}；设为负值（如 {@code -1s}）表示关闭活跃续签限制
     */
    private Duration desktopSessionActiveTimeout = DEFAULT_DESKTOP_SESSION_ACTIVE_TIMEOUT;

    @Override
    public void afterPropertiesSet() {
        resolveDesktopSessionTimeoutSeconds();
        resolveDesktopSessionActiveTimeoutSeconds();
    }

    /**
     * 解析并校验桌面端绝对会话有效期秒数。
     *
     * @return 正整数绝对有效期秒数
     */
    public long resolveDesktopSessionTimeoutSeconds() {
        Duration timeout = desktopSessionTimeout != null ? desktopSessionTimeout : DEFAULT_DESKTOP_SESSION_TIMEOUT;
        long seconds = timeout.getSeconds();
        if (seconds <= 0L) {
            throw new IllegalStateException("ateng.solid.auth.desktop-session-timeout 必须为正数时长");
        }
        return seconds;
    }

    /**
     * 解析并校验桌面端活跃续签超时秒数（负值归一为 Sa-Token 永不闲置过期常量 {@code -1}）。
     *
     * @return 正整数活跃续签秒数或 {@code -1}
     */
    public long resolveDesktopSessionActiveTimeoutSeconds() {
        Duration activeTimeout = desktopSessionActiveTimeout != null
                ? desktopSessionActiveTimeout
                : DEFAULT_DESKTOP_SESSION_ACTIVE_TIMEOUT;
        if (activeTimeout.isZero()) {
            throw new IllegalStateException("ateng.solid.auth.desktop-session-active-timeout 不能为 0，请配置正数时长或 -1s");
        }
        return activeTimeout.isNegative() ? -1L : activeTimeout.getSeconds();
    }
}
