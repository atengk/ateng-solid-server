package io.github.atengk.solid.ext.auditdiff.vo;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.io.Serial;
import java.io.Serializable;
import java.util.Collections;
import java.util.List;

/**
 * 字段级变更对比详情条目视图对象（已完成服务端集合芯片归并及 {@code ENCRYPTED}/{@code REDACTED} 纵深置空）。
 *
 * @author Ateng
 * @since 2026-12-15
 */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class AuditDiffItemVO implements Serializable {

    @Serial
    private static final long serialVersionUID = 1L;

    /**
     * 字段层级路径
     */
    private String fieldPath;

    /**
     * 字段属性短名
     */
    private String fieldName;

    /**
     * 字段可读展示标签
     */
    private String fieldLabel;

    /**
     * 变更类型（{@code ADDED} / {@code MODIFIED} / {@code REMOVED}）
     */
    private String changeType;

    /**
     * 保护级别（{@code NONE} / {@code MASKED} / {@code ENCRYPTED} / {@code REDACTED}）
     */
    private String protectionMode;

    /**
     * 是否命中安全保护防线（脱敏、加密或动态遮蔽）
     */
    private boolean masked;

    /**
     * 是否触发单值长度截断
     */
    private boolean truncated;

    /**
     * 排序权值
     */
    private int order;

    /**
     * 变更前可读展示值
     */
    private String oldDisplayValue;

    /**
     * 变更后可读展示值
     */
    private String newDisplayValue;

    /**
     * 变更前原始值（{@code ENCRYPTED} 与 {@code REDACTED} 强制置空）
     */
    private String oldRawValue;

    /**
     * 变更后原始值（{@code ENCRYPTED} 与 {@code REDACTED} 强制置空）
     */
    private String newRawValue;

    /**
     * 集合字段服务端归并后的新增项可读芯片列表
     */
    @Builder.Default
    private List<String> addedItems = Collections.emptyList();

    /**
     * 集合字段服务端归并后的移除项可读芯片列表
     */
    @Builder.Default
    private List<String> removedItems = Collections.emptyList();
}
