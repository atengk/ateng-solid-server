package io.github.atengk.solid.ext.desktop.enums;

import lombok.AllArgsConstructor;
import lombok.Getter;
import org.springframework.util.StringUtils;

import java.util.Locale;

/**
 * 企业桌面客户端运行操作系统类型枚举，并维护至 Tauri 发版目标平台标识（{@code windows}/{@code darwin}/{@code linux}）的映射。
 *
 * @author Ateng
 * @since 2026-12-30
 */
@Getter
@AllArgsConstructor
public enum DesktopOsType {

    /**
     * Windows 桌面系统
     */
    WINDOWS("WINDOWS", "windows"),

    /**
     * macOS 桌面系统（对应 Tauri 目标平台 {@code darwin}）
     */
    MACOS("MACOS", "darwin"),

    /**
     * Linux 桌面系统
     */
    LINUX("LINUX", "linux");

    private final String code;

    /**
     * 对应 {@code ext_desktop_release.target} 的 Tauri 目标平台标识
     */
    private final String releaseTarget;

    /**
     * 忽略前后空白与大小写解析操作系统类型，兼容 {@code DARWIN} 别名，非法时返回 {@code null}。
     *
     * @param raw 原始操作系统编码
     * @return 匹配的枚举常量或 {@code null}
     */
    public static DesktopOsType fromCode(String raw) {
        if (!StringUtils.hasText(raw)) {
            return null;
        }
        String normalized = raw.trim().toUpperCase(Locale.ROOT);
        if ("DARWIN".equals(normalized)) {
            return MACOS;
        }
        for (DesktopOsType value : values()) {
            if (value.code.equals(normalized)) {
                return value;
            }
        }
        return null;
    }
}
