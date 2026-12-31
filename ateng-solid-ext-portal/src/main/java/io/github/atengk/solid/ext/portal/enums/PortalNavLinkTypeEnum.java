package io.github.atengk.solid.ext.portal.enums;

import lombok.Getter;
import lombok.RequiredArgsConstructor;
import org.springframework.util.StringUtils;

import java.util.Locale;

/**
 * 门户导航链接类型枚举（站内路径、外部链接或纯分组父节点）。
 *
 * @author Ateng
 * @since 2026-12-31
 */
@Getter
@RequiredArgsConstructor
public enum PortalNavLinkTypeEnum {

    /**
     * 站内相对路径（以 {@code /} 开头且禁止 {@code //}）
     */
    INTERNAL("INTERNAL", "站内路径"),

    /**
     * 外部安全链接（{@code https://} 或 {@code http://}）
     */
    EXTERNAL("EXTERNAL", "外部链接"),

    /**
     * 导航分组父节点（无直接跳转链接）
     */
    GROUP("GROUP", "分组节点");

    private final String code;
    private final String desc;

    /**
     * 忽略大小写解析链接类型编码，非法返回 {@code null}。
     *
     * @param raw 原始类型编码
     * @return 对应枚举或 {@code null}
     */
    public static PortalNavLinkTypeEnum fromCode(String raw) {
        if (!StringUtils.hasText(raw)) {
            return null;
        }
        String normalized = raw.trim().toUpperCase(Locale.ROOT);
        for (PortalNavLinkTypeEnum value : values()) {
            if (value.code.equals(normalized)) {
                return value;
            }
        }
        return null;
    }
}
