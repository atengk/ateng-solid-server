package io.github.atengk.solid.ext.desktop.vo;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.time.LocalDateTime;

/**
 * 桌面终端信任与远程擦除审计台账视图对象（物理隔离防伪密钥，绝不包含任何密钥字段）。
 *
 * @author Ateng
 * @since 2026-12-30
 */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class DesktopDeviceVO {

    /**
     * 终端记录主键（对外即 {@code deviceRecordId}）
     */
    private Long id;

    /**
     * 关联员工用户主键
     */
    private Long userId;

    /**
     * 员工登录账号快照
     */
    private String username;

    /**
     * 终端指纹标识（{@code X-Device-Id}）
     */
    private String deviceId;

    /**
     * 终端主机名或展示别名
     */
    private String deviceName;

    /**
     * 操作系统类型（{@code WINDOWS} / {@code MACOS} / {@code LINUX}）
     */
    private String osType;

    /**
     * 操作系统版本摘要
     */
    private String osVersion;

    /**
     * CPU 架构（{@code x86_64} / {@code aarch64}）
     */
    private String arch;

    /**
     * 客户端当前版本号
     */
    private String appVersion;

    /**
     * 客户端订阅更新通道
     */
    private String channel;

    /**
     * 当前信任状态（{@code ACTIVE} / {@code REVOKED} / {@code WIPE_PENDING} / {@code WIPED}）
     */
    private String trustStatus;

    /**
     * 最近一次有效心跳来源 IP
     */
    private String lastIp;

    /**
     * 最近一次有效心跳时间
     */
    private LocalDateTime lastHeartbeatTime;

    /**
     * 吊销或远程擦除原因说明
     */
    private String revokeReason;

    /**
     * 执行吊销操作人
     */
    private String revokedBy;

    /**
     * 执行吊销时间
     */
    private LocalDateTime revokedTime;

    /**
     * 发起远程擦除操作人
     */
    private String wipeRequestedBy;

    /**
     * 发起远程擦除时间
     */
    private LocalDateTime wipeRequestedTime;

    /**
     * 客户端回执本地擦除完成时间
     */
    private LocalDateTime wipedAt;

    /**
     * 是否为当前请求正在使用的终端（在 {@code /devices/my} 中精确标注）
     */
    private Boolean currentDevice;

    /**
     * 创建时间
     */
    private LocalDateTime createTime;

    /**
     * 最近更新时间
     */
    private LocalDateTime updateTime;
}
