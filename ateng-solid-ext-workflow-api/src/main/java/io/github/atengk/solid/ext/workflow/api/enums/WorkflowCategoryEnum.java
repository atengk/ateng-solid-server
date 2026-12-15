package io.github.atengk.solid.ext.workflow.api.enums;

import io.github.atengk.boot.core.annotation.EnumAlias;
import io.github.atengk.boot.core.enums.IBaseEnum;
import lombok.AllArgsConstructor;
import lombok.Getter;

import java.util.Locale;

/**
 * 审批工作流静态业务分类枚举（{@code workflowCategory}），通过系统枚举接口统一暴露，零多租户字典种子负担。
 *
 * @author Ateng
 * @since 2026-12-15
 */
@Getter
@AllArgsConstructor
@EnumAlias("workflowCategory")
public enum WorkflowCategoryEnum implements IBaseEnum<String> {

    /**
     * 综合行政审批
     */
    GENERAL("GENERAL", "综合行政"),

    /**
     * 人事考勤审批
     */
    HR("HR", "人事考勤"),

    /**
     * 财务费控审批
     */
    FINANCE("FINANCE", "财务费控"),

    /**
     * 研发运维变更审批
     */
    IT("IT", "研发运维"),

    /**
     * 采购合同审批
     */
    PURCHASE("PURCHASE", "采购合同"),

    /**
     * 其他分类
     */
    OTHER("OTHER", "其他");

    /**
     * 分类编码
     */
    private final String code;

    /**
     * 分类中文展示名
     */
    private final String label;

    /**
     * 按分类编码（大小写不敏感）查找枚举实例。
     *
     * @param code 分类编码
     * @return 匹配的 {@link WorkflowCategoryEnum}，未命中或为空时返回 {@code null}
     */
    public static WorkflowCategoryEnum fromCode(String code) {
        if (code == null) {
            return null;
        }
        String normalized = code.trim().toUpperCase(Locale.ROOT);
        if (normalized.isEmpty()) {
            return null;
        }
        for (WorkflowCategoryEnum value : values()) {
            if (value.code.equals(normalized)) {
                return value;
            }
        }
        return null;
    }
}
