package io.github.atengk.solid.ext.desktop.result;

import io.github.atengk.boot.core.code.IResultCode;
import lombok.AllArgsConstructor;
import lombok.Getter;

/**
 * 跨平台桌面端发版与终端治理扩展业务错误码枚举（独占分段：{@code 129000 ~ 129999}，实际占用 {@code 129001 ~ 129013}）。
 *
 * @author Ateng
 * @since 2026-12-30
 */
@Getter
@AllArgsConstructor
public enum ExtDesktopResultCode implements IResultCode {

    /**
     * 桌面版本发布记录不存在
     */
    DESKTOP_RELEASE_NOT_FOUND(129001, "桌面版本发布记录不存在"),

    /**
     * 版本发布参数、通道、目标系统、架构、SemVer 语义版本号或 Ed25519 签名格式非法
     */
    DESKTOP_RELEASE_INVALID(129002, "桌面版本发布参数不合法"),

    /**
     * 同通道、目标系统、架构下的版本号已存在
     */
    DESKTOP_RELEASE_DUPLICATE(129003, "相同通道与平台架构下的版本号已存在"),

    /**
     * 已发布状态版本禁止直接删除，须先下线
     */
    DESKTOP_RELEASE_PUBLISHED_CANNOT_DELETE(129004, "已发布版本禁止直接删除，请先下线后再操作"),

    /**
     * 安装包下载地址协议不安全（默认仅允许 https://）
     */
    DESKTOP_RELEASE_DOWNLOAD_URL_INSECURE(129005, "安装包下载地址必须使用安全的 HTTPS 协议"),

    /**
     * 桌面终端信任记录不存在
     */
    DESKTOP_DEVICE_NOT_FOUND(129006, "桌面终端记录不存在"),

    /**
     * 桌面终端请求头缺失（需携带 X-Client-Device=DESKTOP 与合规 X-Device-Id）或入参非法
     */
    DESKTOP_DEVICE_REQUEST_INVALID(129007, "桌面终端请求头或参数不合法"),

    /**
     * 终端状态流转非法或尝试自擦除当前正在操作的本机设备
     */
    DESKTOP_DEVICE_STATE_INVALID(129008, "当前终端状态不支持该操作"),

    /**
     * 桌面终端已被管理员吊销信任，禁止继续接入
     */
    DESKTOP_DEVICE_REVOKED(129009, "当前桌面终端已被吊销信任，禁止继续接入"),

    /**
     * 桌面终端已触发远程安全擦除（锁定错码：客户端须立即清空 Keychain 与离线隔离库并回执 wipe-ack）
     */
    DESKTOP_DEVICE_WIPE_REQUIRED(129010, "当前桌面终端已触发远程安全擦除指令"),

    /**
     * 桌面终端已完成擦除，须经管理员恢复信任或重新初始化设备指纹后方可重新接入
     */
    DESKTOP_DEVICE_ALREADY_WIPED(129011, "当前桌面终端已完成擦除，请重新初始化或联系管理员恢复信任"),

    /**
     * 匿名远程擦除防伪签名无效、时钟偏移超限或一次性 nonce 重放
     */
    DESKTOP_DEVICE_PROOF_INVALID(129012, "终端防伪签名无效或已过期"),

    /**
     * 桌面版本发布仅限平台默认租户管理员操作
     */
    DESKTOP_RELEASE_PLATFORM_ONLY(129013, "桌面版本发布仅限平台默认租户管理员操作");

    /**
     * 6 位唯一业务状态码
     */
    private final Integer code;

    /**
     * 默认中文业务提示文案
     */
    private final String msg;
}
