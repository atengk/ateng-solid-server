package io.github.atengk.solid.ext.portal.enums;

import lombok.Getter;
import lombok.RequiredArgsConstructor;

import java.util.Locale;

/**
 * 门户商机留资线索跟进状态机枚举。
 *
 * @author Ateng
 * @since 2026-12-31
 */
@Getter
@RequiredArgsConstructor
public enum PortalLeadStatusEnum {

    /**
     * 待跟进（新建初始态）
     */
    NEW("NEW", "待跟进"),

    /**
     * 跟进中
     */
    FOLLOWING("FOLLOWING", "跟进中"),

    /**
     * 已转化
     */
    CONVERTED("CONVERTED", "已转化"),

    /**
     * 无效线索
     */
    INVALID("INVALID", "无效线索");

    private final String code;
    private final String label;

    /**
     * 按编码忽略大小写解析状态枚举。
     *
     * @param code 原始编码
     * @return 匹配的枚举，非法返回 {@code null}
     */
    public static PortalLeadStatusEnum fromCode(String code) {
        if (code == null || code.isBlank()) {
            return null;
        }
        String normalized = code.trim().toUpperCase(Locale.ROOT);
        for (PortalLeadStatusEnum value : values()) {
            if (value.code.equals(normalized)) {
                return value;
            }
        }
        return null;
    }

    /**
     * 获取编码对应的中文展示名（未匹配回退原编码）。
     *
     * @param code 状态编码
     * @return 中文展示名
     */
    public static String labelOf(String code) {
        PortalLeadStatusEnum parsed = fromCode(code);
        return parsed != null ? parsed.label : (code != null ? code : "");
    }
}
