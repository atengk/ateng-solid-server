package io.github.atengk.solid.ext.message.enums;

import lombok.AllArgsConstructor;
import lombok.Getter;

/**
 * 单目标消息发送台账状态枚举。
 *
 * @author Ateng
 * @since 2026-12-13
 */
@Getter
@AllArgsConstructor
public enum MessageLogStatus {

    /**
     * 外部网关投递成功
     */
    SUCCESS("发送成功"),

    /**
     * 外部网关投递或渲染前置校验失败
     */
    FAILED("发送失败");

    /**
     * 中文说明
     */
    private final String description;
}
