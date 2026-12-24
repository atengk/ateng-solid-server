package io.github.atengk.solid.ext.mall.enums;

import lombok.Getter;
import lombok.RequiredArgsConstructor;

import java.util.Locale;

/**
 * 商城后台 SKU 快捷调整库存模式枚举。
 *
 * @author Ateng
 * @since 2026-12-25
 */
@Getter
@RequiredArgsConstructor
public enum MallStockAdjustMode {

    /**
     * 覆盖设置为目标库存数量
     */
    SET("SET"),

    /**
     * 原子增加指定数量
     */
    INCREASE("INCREASE"),

    /**
     * 条件原子扣减指定数量
     */
    DECREASE("DECREASE");

    private final String code;

    /**
     * 按编码忽略大小写解析枚举，未命中返回 {@code null}。
     *
     * @param raw 原始编码
     * @return 对应枚举或 {@code null}
     */
    public static MallStockAdjustMode fromCode(String raw) {
        if (raw == null || raw.isBlank()) {
            return null;
        }
        String normalized = raw.trim().toUpperCase(Locale.ROOT);
        for (MallStockAdjustMode value : values()) {
            if (value.code.equals(normalized)) {
                return value;
            }
        }
        return null;
    }
}
