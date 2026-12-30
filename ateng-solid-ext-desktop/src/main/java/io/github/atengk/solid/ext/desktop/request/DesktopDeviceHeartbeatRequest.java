package io.github.atengk.solid.ext.desktop.request;

import lombok.Data;

/**
 * 桌面客户端认证心跳上报请求体（{@code POST /admin/ext/desktop/devices/heartbeat}）。
 *
 * @author Ateng
 * @since 2026-12-30
 */
@Data
public class DesktopDeviceHeartbeatRequest {

    /**
     * 终端主机名或展示别名（可选，<= 128 字符）
     */
    private String deviceName;

    /**
     * 操作系统类型（必填，{@code WINDOWS} / {@code MACOS} / {@code LINUX}）
     */
    private String osType;

    /**
     * 操作系统版本摘要（可选，<= 64 字符）
     */
    private String osVersion;

    /**
     * CPU 架构（可选，{@code x86_64} / {@code aarch64}）
     */
    private String arch;

    /**
     * 桌面客户端当前 SemVer 2.0 版本号（必填，如 {@code 1.2.0}）
     */
    private String appVersion;

    /**
     * 客户端订阅更新通道（可选，默认 {@code stable}，允许 {@code stable} / {@code beta}）
     */
    private String channel;
}
