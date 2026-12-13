package io.github.atengk.solid.ext.message.enums;

import lombok.AllArgsConstructor;
import lombok.Getter;

/**
 * 消息发送台账收件目标类型枚举。
 *
 * @author Ateng
 * @since 2026-12-13
 */
@Getter
@AllArgsConstructor
public enum MessageReceiverType {

    /**
     * 手机号码（短信渠道）
     */
    PHONE("手机号"),

    /**
     * 电子邮箱（邮件渠道）
     */
    EMAIL("电子邮箱"),

    /**
     * 系统内部用户主键解析目标
     */
    USER_ID("系统用户"),

    /**
     * 协同群机器人渠道本身
     */
    ROBOT("群机器人");

    /**
     * 中文说明
     */
    private final String description;
}
