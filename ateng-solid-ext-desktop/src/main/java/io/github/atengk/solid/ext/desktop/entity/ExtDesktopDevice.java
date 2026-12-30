package io.github.atengk.solid.ext.desktop.entity;

import com.baomidou.mybatisplus.annotation.TableField;
import com.baomidou.mybatisplus.annotation.TableName;
import io.github.atengk.boot.mybatisplus.annotation.FieldEncrypt;
import io.github.atengk.boot.mybatisplus.entity.BaseEntity;
import io.github.atengk.boot.mybatisplus.entity.TenantAware;
import io.github.atengk.boot.mybatisplus.handler.StrictEncryptTypeHandler;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;
import lombok.ToString;

import java.io.Serial;
import java.time.LocalDateTime;

/**
 * 租户隔离内部员工桌面终端信任与远程擦除审计台账实体，映射无软删表 {@code ext_desktop_device}。
 * <p>
 * 主键 {@code id} 对外即客户端持久保存的 {@code deviceRecordId}；防伪对称密钥 {@code deviceSecretEnc}
 * 通过 {@link StrictEncryptTypeHandler} 随机 IV 严格加解密落盘，且禁止序列化至日志与视图对象。
 * </p>
 *
 * @author Ateng
 * @since 2026-12-30
 */
@Getter
@Setter
@NoArgsConstructor
@ToString(callSuper = true, exclude = "deviceSecretEnc")
@TableName(value = "ext_desktop_device", autoResultMap = true)
public class ExtDesktopDevice extends BaseEntity implements TenantAware<Long> {

    @Serial
    private static final long serialVersionUID = 1L;

    /**
     * 所属归属租户主键（0 为平台默认租户）
     */
    private Long tenantId;

    /**
     * 关联内部员工 {@code sys_user} 主键
     */
    private Long userId;

    /**
     * 员工登录账号冗余快照（便于管理台检索与离职后回显）
     */
    private String username;

    /**
     * 桌面终端唯一指纹标识（{@code X-Device-Id}）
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
     * 桌面客户端 SemVer 2.0 版本号
     */
    private String appVersion;

    /**
     * 客户端订阅通道（{@code stable} / {@code beta}）
     */
    private String channel;

    /**
     * 服务端签发的 32 字节防伪对称密钥密文（恢复信任时清空为 {@code null} 迫使下次心跳密钥轮换）
     */
    @FieldEncrypt(failOnDecryptError = true)
    @TableField(typeHandler = StrictEncryptTypeHandler.class)
    private String deviceSecretEnc;

    /**
     * 终端信任状态（{@code ACTIVE} / {@code REVOKED} / {@code WIPE_PENDING} / {@code WIPED}）
     */
    private String trustStatus;

    /**
     * 最近一次有效心跳来源客户端 IP
     */
    private String lastIp;

    /**
     * 最近一次有效心跳时间
     */
    private LocalDateTime lastHeartbeatTime;

    /**
     * 吊销或发起远程擦除原因说明
     */
    private String revokeReason;

    /**
     * 执行吊销操作人账号
     */
    private String revokedBy;

    /**
     * 执行吊销时间
     */
    private LocalDateTime revokedTime;

    /**
     * 发起远程擦除操作人账号
     */
    private String wipeRequestedBy;

    /**
     * 发起远程擦除时间
     */
    private LocalDateTime wipeRequestedTime;

    /**
     * 客户端回执本地离线隔离库销毁完成时间
     */
    private LocalDateTime wipedAt;
}
