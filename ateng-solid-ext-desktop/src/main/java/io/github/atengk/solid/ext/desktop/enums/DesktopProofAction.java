package io.github.atengk.solid.ext.desktop.enums;

import lombok.AllArgsConstructor;
import lombok.Getter;

/**
 * 匿名防伪远程擦除端点 HMAC-SHA256 签名动作前缀枚举，用于彻底阻断跨端点签名重放。
 *
 * @author Ateng
 * @since 2026-12-30
 */
@Getter
@AllArgsConstructor
public enum DesktopProofAction {

    /**
     * 匿名远程擦除状态核验（{@code POST /public/ext/desktop/devices/wipe-check}）
     */
    WIPE_CHECK("WIPE_CHECK"),

    /**
     * 匿名远程擦除完成审计回执（{@code POST /public/ext/desktop/devices/wipe-ack}）
     */
    WIPE_ACK("WIPE_ACK");

    private final String code;
}
