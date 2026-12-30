package io.github.atengk.solid.ext.workspace.enums;

import lombok.AllArgsConstructor;
import lombok.Getter;
import org.springframework.util.StringUtils;

/**
 * Local-First 同步推送单条操作动作枚举。
 *
 * @author Ateng
 * @since 2026-12-30
 */
@Getter
@AllArgsConstructor
public enum WorkspaceSyncAction {

    /**
     * 新增或更新记录
     */
    UPSERT("UPSERT"),

    /**
     * 逻辑删除记录（生成同步墓碑）
     */
    DELETE("DELETE");

    private final String code;

    /**
     * 忽略前后空白与大小写解析同步动作，不匹配时返回 {@code null}。
     *
     * @param raw 原始动作字符串
     * @return 匹配的枚举常量或 {@code null}
     */
    public static WorkspaceSyncAction fromCode(String raw) {
        if (!StringUtils.hasText(raw)) {
            return null;
        }
        String normalized = raw.trim().toUpperCase();
        for (WorkspaceSyncAction value : values()) {
            if (value.code.equals(normalized)) {
                return value;
            }
        }
        return null;
    }
}
