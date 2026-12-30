package io.github.atengk.solid.ext.desktop.request;

import lombok.Data;

/**
 * 桌面终端吊销或发起远程安全擦除操作请求体（可选审计原因，<= 255 字符）。
 *
 * @author Ateng
 * @since 2026-12-30
 */
@Data
public class DesktopDeviceActionRequest {

    /**
     * 吊销或远程擦除原因说明（可选，不超过 255 字符）
     */
    private String reason;
}
