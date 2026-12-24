package io.github.atengk.solid.ext.mall.enums;

import lombok.Getter;
import lombok.RequiredArgsConstructor;

import java.util.Locale;

/**
 * 商城结算与下单来源模式枚举。
 *
 * @author Ateng
 * @since 2026-12-25
 */
@Getter
@RequiredArgsConstructor
public enum MallCheckoutSource {

    /**
     * 购物车勾选结算（成单同事务清理已购行）
     */
    CART("CART"),

    /**
     * 商品详情直购（不改动购物车）
     */
    DIRECT_BUY("DIRECT_BUY");

    private final String code;

    /**
     * 按编码忽略大小写解析枚举，未命中返回 {@code null}。
     *
     * @param raw 原始编码
     * @return 对应枚举或 {@code null}
     */
    public static MallCheckoutSource fromCode(String raw) {
        if (raw == null || raw.isBlank()) {
            return null;
        }
        String normalized = raw.trim().toUpperCase(Locale.ROOT);
        for (MallCheckoutSource value : values()) {
            if (value.code.equals(normalized)) {
                return value;
            }
        }
        return null;
    }
}
