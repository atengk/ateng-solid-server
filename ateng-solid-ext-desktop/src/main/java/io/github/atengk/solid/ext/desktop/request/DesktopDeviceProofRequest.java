package io.github.atengk.solid.ext.desktop.request;

import lombok.Data;
import lombok.ToString;

/**
 * 匿名防伪远程擦除核验与审计回执统一请求体（{@code /public/ext/desktop/devices/{wipe-check,wipe-ack}}）。
 *
 * @author Ateng
 * @since 2026-12-30
 */
@Data
@ToString(exclude = "signature")
public class DesktopDeviceProofRequest {

    /**
     * 服务端签发的桌面终端台账主键（即 {@code ext_desktop_device.id}，用于消歧共享工位机多账号记录）
     */
    private Long deviceRecordId;

    /**
     * 桌面终端指纹标识（{@code X-Device-Id}）
     */
    private String deviceId;

    /**
     * 请求签发时间戳（Unix Epoch 秒，须落在 {@code ±proofMaxSkew} 时间窗内）
     */
    private Long timestamp;

    /**
     * 一次性防重放随机串（16~64 位安全字符 {@code [a-zA-Z0-9._:-]}）
     */
    private String nonce;

    /**
     * 带动作前缀原文的 HMAC-SHA256 Base64 签名
     */
    private String signature;
}
