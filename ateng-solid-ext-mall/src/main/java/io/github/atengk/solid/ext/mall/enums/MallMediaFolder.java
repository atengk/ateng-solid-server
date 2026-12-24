package io.github.atengk.solid.ext.mall.enums;

import lombok.Getter;
import lombok.RequiredArgsConstructor;

import java.util.Locale;

/**
 * 商城公开运营素材上传目录白名单枚举。
 *
 * @author Ateng
 * @since 2026-12-25
 */
@Getter
@RequiredArgsConstructor
public enum MallMediaFolder {

    /**
     * 首页轮播图
     */
    BANNER("banner"),

    /**
     * 商品分类图标
     */
    CATEGORY("category"),

    /**
     * 商品主图、轮播图与详情图
     */
    PRODUCT("product"),

    /**
     * 商品规格 SKU 图
     */
    SKU("sku");

    private final String code;

    /**
     * 按目录编码忽略大小写解析枚举，未命中返回 {@code null}。
     *
     * @param raw 原始目录名
     * @return 对应枚举或 {@code null}
     */
    public static MallMediaFolder fromCode(String raw) {
        if (raw == null || raw.isBlank()) {
            return null;
        }
        String normalized = raw.trim().toLowerCase(Locale.ROOT);
        for (MallMediaFolder value : values()) {
            if (value.code.equals(normalized)) {
                return value;
            }
        }
        return null;
    }
}
