package io.github.atengk.solid.ext.mall.enums;

import lombok.Getter;
import lombok.RequiredArgsConstructor;

import java.util.Locale;

/**
 * 商城首页轮播站内白名单跳转类型枚举。
 *
 * @author Ateng
 * @since 2026-12-25
 */
@Getter
@RequiredArgsConstructor
public enum MallBannerLinkType {

    /**
     * 跳转至商品详情页
     */
    PRODUCT("PRODUCT"),

    /**
     * 跳转至商品分类列表页
     */
    CATEGORY("CATEGORY"),

    /**
     * 纯展示无跳转
     */
    NONE("NONE");

    private final String code;

    /**
     * 按编码忽略大小写解析枚举，未命中返回 {@code null}。
     *
     * @param raw 原始编码
     * @return 对应枚举或 {@code null}
     */
    public static MallBannerLinkType fromCode(String raw) {
        if (raw == null || raw.isBlank()) {
            return null;
        }
        String normalized = raw.trim().toUpperCase(Locale.ROOT);
        for (MallBannerLinkType value : values()) {
            if (value.code.equals(normalized)) {
                return value;
            }
        }
        return null;
    }
}
