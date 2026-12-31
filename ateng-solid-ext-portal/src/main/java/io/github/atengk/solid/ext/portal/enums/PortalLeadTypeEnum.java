package io.github.atengk.solid.ext.portal.enums;

import lombok.Getter;
import lombok.RequiredArgsConstructor;

import java.util.Locale;

/**
 * 门户匿名商机留资咨询类型枚举。
 *
 * @author Ateng
 * @since 2026-12-31
 */
@Getter
@RequiredArgsConstructor
public enum PortalLeadTypeEnum {

    /**
     * 预约产品演示
     */
    DEMO("DEMO", "预约演示"),

    /**
     * 商业授权咨询
     */
    LICENSE("LICENSE", "商业授权"),

    /**
     * 定制开发与私有化部署
     */
    CUSTOM("CUSTOM", "定制开发"),

    /**
     * 其他商务咨询
     */
    OTHER("OTHER", "其他咨询");

    private final String code;
    private final String label;

    /**
     * 按编码忽略大小写解析枚举。
     *
     * @param code 原始编码
     * @return 匹配的枚举，非法返回 {@code null}
     */
    public static PortalLeadTypeEnum fromCode(String code) {
        if (code == null || code.isBlank()) {
            return null;
        }
        String normalized = code.trim().toUpperCase(Locale.ROOT);
        for (PortalLeadTypeEnum value : values()) {
            if (value.code.equals(normalized)) {
                return value;
            }
        }
        return null;
    }

    /**
     * 获取编码对应的中文展示名（未匹配回退原编码）。
     *
     * @param code 类型编码
     * @return 中文展示名
     */
    public static String labelOf(String code) {
        PortalLeadTypeEnum parsed = fromCode(code);
        return parsed != null ? parsed.label : (code != null ? code : "");
    }
}
