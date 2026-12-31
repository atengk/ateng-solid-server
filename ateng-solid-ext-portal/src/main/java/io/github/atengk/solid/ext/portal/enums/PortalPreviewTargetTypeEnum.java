package io.github.atengk.solid.ext.portal.enums;

import lombok.Getter;
import lombok.RequiredArgsConstructor;

import java.util.Locale;

/**
 * 门户 10 分钟只读草稿预览令牌（{@code ptk_}）适用目标类型枚举。
 *
 * @author Ateng
 * @since 2026-12-31
 */
@Getter
@RequiredArgsConstructor
public enum PortalPreviewTargetTypeEnum {

    /**
     * 首页整页编排预览（含草稿启用区块）
     */
    HOME("HOME", "首页整页"),

    /**
     * 单条内容或帮助文档详情预览（含草稿/定时/下线态）
     */
    ENTRY("ENTRY", "单条内容详情");

    private final String code;
    private final String label;

    /**
     * 按编码忽略大小写解析预览目标类型。
     *
     * @param code 原始编码
     * @return 匹配的枚举，非法返回 {@code null}
     */
    public static PortalPreviewTargetTypeEnum fromCode(String code) {
        if (code == null || code.isBlank()) {
            return null;
        }
        String normalized = code.trim().toUpperCase(Locale.ROOT);
        for (PortalPreviewTargetTypeEnum value : values()) {
            if (value.code.equals(normalized)) {
                return value;
            }
        }
        return null;
    }
}
