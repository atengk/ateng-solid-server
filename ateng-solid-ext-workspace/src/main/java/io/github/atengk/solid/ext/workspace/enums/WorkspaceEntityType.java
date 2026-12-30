package io.github.atengk.solid.ext.workspace.enums;

import lombok.AllArgsConstructor;
import lombok.Getter;
import org.springframework.util.StringUtils;

/**
 * 个人效率工作空间支持增量同步的业务实体类型枚举。
 *
 * @author Ateng
 * @since 2026-12-30
 */
@Getter
@AllArgsConstructor
public enum WorkspaceEntityType {

    /**
     * 长文本 Markdown 便签（严格版本校验 + 冲突副本保护）
     */
    NOTE("NOTE"),

    /**
     * 三列待办看板条目（墓碑优先 + 时间戳 LWW）
     */
    TODO("TODO"),

    /**
     * 常用文本片段（墓碑优先 + 时间戳 LWW）
     */
    SNIPPET("SNIPPET");

    private final String code;

    /**
     * 忽略前后空白与大小写解析实体类型，不匹配时返回 {@code null}。
     *
     * @param raw 原始实体类型字符串
     * @return 匹配的枚举常量或 {@code null}
     */
    public static WorkspaceEntityType fromCode(String raw) {
        if (!StringUtils.hasText(raw)) {
            return null;
        }
        String normalized = raw.trim().toUpperCase();
        for (WorkspaceEntityType value : values()) {
            if (value.code.equals(normalized)) {
                return value;
            }
        }
        return null;
    }
}
