package io.github.atengk.solid.ext.message.enums;

import lombok.AllArgsConstructor;
import lombok.Getter;

import java.util.Locale;

/**
 * 消息模板正文体裁枚举（受通道类型白名单约束）。
 *
 * @author Ateng
 * @since 2026-12-13
 */
@Getter
@AllArgsConstructor
public enum MessageContentType {

    /**
     * 纯文本（适用于短信、纯文本邮件与群机器人文本消息）
     */
    TEXT("TEXT", "纯文本"),

    /**
     * Markdown（仅适用于企微、钉钉、飞书群机器人）
     */
    MARKDOWN("MARKDOWN", "Markdown"),

    /**
     * 交互卡片（仅适用于企微、钉钉、飞书群机器人）
     */
    CARD("CARD", "交互卡片"),

    /**
     * HTML 富文本（仅适用于电子邮件正文，管理端预览强制走沙箱隔离）
     */
    HTML("HTML", "HTML");

    /**
     * 标准编码
     */
    private final String code;

    /**
     * 中文显示描述
     */
    private final String description;

    /**
     * 按忽略大小写方式解析体裁枚举，无效值返回 {@code null}。
     *
     * @param raw 原始编码字符串
     * @return 解析后的体裁枚举或 {@code null}
     */
    public static MessageContentType fromCode(String raw) {
        if (raw == null || raw.isBlank()) {
            return null;
        }
        String normalized = raw.trim().toUpperCase(Locale.ROOT);
        for (MessageContentType type : values()) {
            if (type.name().equals(normalized)) {
                return type;
            }
        }
        return null;
    }
}
