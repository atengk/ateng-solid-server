package io.github.atengk.solid.ext.portal.enums;

import lombok.Getter;
import lombok.RequiredArgsConstructor;
import org.springframework.util.StringUtils;

import java.util.Locale;

/**
 * 门户导航位置枚举（页头 / 页脚）。
 *
 * @author Ateng
 * @since 2026-12-31
 */
@Getter
@RequiredArgsConstructor
public enum PortalNavPositionEnum {

    /**
     * 页头主导航
     */
    HEADER("HEADER", "页头导航"),

    /**
     * 页脚导航
     */
    FOOTER("FOOTER", "页脚导航");

    private final String code;
    private final String desc;

    /**
     * 忽略大小写解析导航位置编码，非法返回 {@code null}。
     *
     * @param raw 原始位置编码
     * @return 对应枚举或 {@code null}
     */
    public static PortalNavPositionEnum fromCode(String raw) {
        if (!StringUtils.hasText(raw)) {
            return null;
        }
        String normalized = raw.trim().toUpperCase(Locale.ROOT);
        for (PortalNavPositionEnum value : values()) {
            if (value.code.equals(normalized)) {
                return value;
            }
        }
        return null;
    }
}
