package io.github.atengk.solid.common.spi.audit;

import java.io.Serial;
import java.io.Serializable;
import java.util.List;
import java.util.Objects;

/**
 * 显式声明式关联集合字段变更对比描述，适用于角色、岗位、菜单、部门等多值绑定关系。
 *
 * @param fieldName  字段英文名（如 {@code roleIds}、{@code postIds}）
 * @param fieldLabel 字段中文展示名
 * @param oldItems   变更前集合元素值对列表（自动归一化为空安全不可变列表）
 * @param newItems   变更后集合元素值对列表（自动归一化为空安全不可变列表）
 * @param order      字段排序权值（升序）
 * @author Ateng
 * @since 2026-12-15
 */
public record AuditDiffCollectionSpec(
        String fieldName,
        String fieldLabel,
        List<AuditDiffLabeledValue> oldItems,
        List<AuditDiffLabeledValue> newItems,
        int order
) implements Serializable {

    @Serial
    private static final long serialVersionUID = 1L;

    public AuditDiffCollectionSpec {
        oldItems = normalizeItems(oldItems);
        newItems = normalizeItems(newItems);
    }

    /**
     * 创建关联集合字段变更对比描述。
     *
     * @param fieldName  字段英文名
     * @param fieldLabel 字段中文展示名
     * @param oldItems   变更前集合元素列表
     * @param newItems   变更后集合元素列表
     * @param order      展示排序权值
     * @return {@link AuditDiffCollectionSpec} 实例
     */
    public static AuditDiffCollectionSpec of(String fieldName, String fieldLabel,
                                               List<AuditDiffLabeledValue> oldItems,
                                               List<AuditDiffLabeledValue> newItems,
                                               int order) {
        return new AuditDiffCollectionSpec(fieldName, fieldLabel, oldItems, newItems, order);
    }

    private static List<AuditDiffLabeledValue> normalizeItems(List<AuditDiffLabeledValue> source) {
        if (source == null || source.isEmpty()) {
            return List.of();
        }
        return source.stream()
                .filter(Objects::nonNull)
                .toList();
    }
}
