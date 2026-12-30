package io.github.atengk.solid.ext.desktop.enums;

import lombok.AllArgsConstructor;
import lombok.Getter;
import org.springframework.util.StringUtils;

import java.util.Locale;

/**
 * 企业桌面终端四态信任生命周期枚举（{@code ACTIVE} / {@code REVOKED} / {@code WIPE_PENDING} / {@code WIPED}）。
 *
 * @author Ateng
 * @since 2026-12-30
 */
@Getter
@AllArgsConstructor
public enum DesktopDeviceTrustStatus {

    /**
     * 正常受信任状态
     */
    ACTIVE("ACTIVE"),

    /**
     * 已吊销信任（禁止接入但保留本地隔离库，支持管理员恢复信任）
     */
    REVOKED("REVOKED"),

    /**
     * 待远程安全擦除（已强退会话，等待客户端经匿名防伪协议销毁本地隔离库并回执）
     */
    WIPE_PENDING("WIPE_PENDING"),

    /**
     * 已完成远程安全擦除（客户端已上报擦除回执）
     */
    WIPED("WIPED");

    private final String code;

    /**
     * 忽略前后空白与大小写解析终端信任状态，非法时返回 {@code null}。
     *
     * @param raw 原始状态编码
     * @return 匹配的枚举常量或 {@code null}
     */
    public static DesktopDeviceTrustStatus fromCode(String raw) {
        if (!StringUtils.hasText(raw)) {
            return null;
        }
        String normalized = raw.trim().toUpperCase(Locale.ROOT);
        for (DesktopDeviceTrustStatus value : values()) {
            if (value.code.equals(normalized)) {
                return value;
            }
        }
        return null;
    }
}
