package io.github.atengk.solid.ext.portal.enums;

import lombok.Getter;
import lombok.RequiredArgsConstructor;

import java.util.Locale;

/**
 * 门户首页结构化区块发布状态枚举（草稿 / 已发布）。
 *
 * @author Ateng
 * @since 2026-12-31
 */
@Getter
@RequiredArgsConstructor
public enum PortalBlockStatusEnum {

    /**
     * 草稿（仅管理端与有效 HOME 草稿预览令牌可见）
     */
    DRAFT("DRAFT", "草稿"),

    /**
     * 已发布（对公网访客可见）
     */
    PUBLISHED("PUBLISHED", "已发布");

    private final String code;
    private final String label;

    /**
     * 按状态编码忽略大小写解析枚举。
     *
     * @param code 原始状态编码
     * @return 匹配的枚举，非法返回 {@code null}
     */
    public static PortalBlockStatusEnum fromCode(String code) {
        if (code == null || code.isBlank()) {
            return null;
        }
        String normalized = code.trim().toUpperCase(Locale.ROOT);
        for (PortalBlockStatusEnum value : values()) {
            if (value.code.equals(normalized)) {
                return value;
            }
        }
        return null;
    }
}
