package io.github.atengk.solid.ext.workspace.enums;

import lombok.AllArgsConstructor;
import lombok.Getter;
import org.springframework.util.StringUtils;

/**
 * 个人三列待办看板状态枚举（{@code TODO} / {@code DOING} / {@code DONE}）。
 *
 * @author Ateng
 * @since 2026-12-30
 */
@Getter
@AllArgsConstructor
public enum WorkspaceTodoStatus {

    /**
     * 待开始
     */
    TODO("TODO"),

    /**
     * 进行中
     */
    DOING("DOING"),

    /**
     * 已完成
     */
    DONE("DONE");

    private final String code;

    /**
     * 忽略前后空白与大小写解析待办状态，不匹配时返回 {@code null}。
     *
     * @param raw 原始状态字符串
     * @return 匹配的枚举常量或 {@code null}
     */
    public static WorkspaceTodoStatus fromCode(String raw) {
        if (!StringUtils.hasText(raw)) {
            return null;
        }
        String normalized = raw.trim().toUpperCase();
        for (WorkspaceTodoStatus value : values()) {
            if (value.code.equals(normalized)) {
                return value;
            }
        }
        return null;
    }
}
