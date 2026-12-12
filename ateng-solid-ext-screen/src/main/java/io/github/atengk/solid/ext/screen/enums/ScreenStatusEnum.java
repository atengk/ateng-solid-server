package io.github.atengk.solid.ext.screen.enums;

import lombok.AllArgsConstructor;
import lombok.Getter;

import java.util.Locale;

/**
 * 实时数据大屏生命周期状态枚举（{@code DRAFT} / {@code PUBLISHED} / {@code OFFLINE}）。
 *
 * @author Ateng
 * @since 2026-12-12
 */
@Getter
@AllArgsConstructor
public enum ScreenStatusEnum {

    /**
     * 草稿态（尚未发布或仅在编辑草稿）
     */
    DRAFT("DRAFT", "草稿"),

    /**
     * 已发布（线上可访问 published 运行态与公开投屏）
     */
    PUBLISHED("PUBLISHED", "已发布"),

    /**
     * 已下线（保留已发布快照与分享配置，暂停公开投屏）
     */
    OFFLINE("OFFLINE", "已下线");

    /**
     * 持久化状态编码
     */
    private final String code;

    /**
     * 中文状态名称
     */
    private final String label;

    /**
     * 按忽略大小写解析状态编码；空白输入返回 {@code null}，未知状态抛出异常。
     *
     * @param rawCode 原始状态字符串
     * @return 解析后的状态枚举或 {@code null}
     */
    public static ScreenStatusEnum parseNullable(String rawCode) {
        if (rawCode == null || rawCode.trim().isEmpty()) {
            return null;
        }
        String normalized = rawCode.trim().toUpperCase(Locale.ROOT);
        for (ScreenStatusEnum value : values()) {
            if (value.code.equals(normalized)) {
                return value;
            }
        }
        throw new IllegalArgumentException("不支持的大屏状态值: " + rawCode);
    }
}
