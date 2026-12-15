package io.github.atengk.solid.common.spi.audit;

import java.io.Serial;
import java.io.Serializable;

/**
 * 同步固化译文的集合元素值对，保留原始机读值与当时可读展示名快照。
 *
 * @param rawValue     原始机读标识（如主键字符串或编码值）
 * @param displayLabel 当时固化的人类可读展示名称
 * @author Ateng
 * @since 2026-12-15
 */
public record AuditDiffLabeledValue(
        String rawValue,
        String displayLabel
) implements Serializable {

    @Serial
    private static final long serialVersionUID = 1L;

    /**
     * 创建集合元素值对实例。
     *
     * @param rawValue     原始机读标识
     * @param displayLabel 当时可读展示名称
     * @return {@link AuditDiffLabeledValue} 实例
     */
    public static AuditDiffLabeledValue of(String rawValue, String displayLabel) {
        return new AuditDiffLabeledValue(rawValue, displayLabel);
    }
}
