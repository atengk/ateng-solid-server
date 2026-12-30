package io.github.atengk.solid.ext.workspace.enums;

import lombok.AllArgsConstructor;
import lombok.Getter;
import org.springframework.util.StringUtils;

/**
 * 个人待办看板优先级枚举（{@code LOW} / {@code MEDIUM} / {@code HIGH}）。
 *
 * @author Ateng
 * @since 2026-12-30
 */
@Getter
@AllArgsConstructor
public enum WorkspaceTodoPriority {

    /**
     * 低优先级
     */
    LOW("LOW"),

    /**
     * 中优先级（默认）
     */
    MEDIUM("MEDIUM"),

    /**
     * 高优先级
     */
    HIGH("HIGH");

    private final String code;

    /**
     * 忽略前后空白与大小写解析优先级，不匹配时返回 {@code null}。
     *
     * @param raw 原始优先级字符串
     * @return 匹配的枚举常量或 {@code null}
     */
    public static WorkspaceTodoPriority fromCode(String raw) {
        if (!StringUtils.hasText(raw)) {
            return null;
        }
        String normalized = raw.trim().toUpperCase();
        for (WorkspaceTodoPriority value : values()) {
            if (value.code.equals(normalized)) {
                return value;
            }
        }
        return null;
    }
}
