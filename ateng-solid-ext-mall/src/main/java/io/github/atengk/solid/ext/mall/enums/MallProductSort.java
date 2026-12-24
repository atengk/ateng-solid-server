package io.github.atengk.solid.ext.mall.enums;

import lombok.Getter;
import lombok.RequiredArgsConstructor;

import java.util.Locale;

/**
 * 商城公开商品分页排序模式枚举。
 *
 * @author Ateng
 * @since 2026-12-25
 */
@Getter
@RequiredArgsConstructor
public enum MallProductSort {

    /**
     * 默认综合排序（sort 升序、id 倒序）
     */
    DEFAULT("DEFAULT"),

    /**
     * 销量降序
     */
    SALES_DESC("SALES_DESC"),

    /**
     * 最低售价升序
     */
    PRICE_ASC("PRICE_ASC"),

    /**
     * 最低售价降序
     */
    PRICE_DESC("PRICE_DESC");

    private final String code;

    /**
     * 按编码忽略大小写解析排序模式，缺省或未命中返回 {@link #DEFAULT}。
     *
     * @param raw 原始排序编码
     * @return 规范化排序枚举
     */
    public static MallProductSort fromCodeOrDefault(String raw) {
        if (raw == null || raw.isBlank()) {
            return DEFAULT;
        }
        String normalized = raw.trim().toUpperCase(Locale.ROOT);
        for (MallProductSort value : values()) {
            if (value.code.equals(normalized)) {
                return value;
            }
        }
        return DEFAULT;
    }

    /**
     * 按编码忽略大小写解析枚举，未命中返回 {@code null}。
     *
     * @param raw 原始编码
     * @return 对应枚举或 {@code null}
     */
    public static MallProductSort fromCode(String raw) {
        if (raw == null || raw.isBlank()) {
            return null;
        }
        String normalized = raw.trim().toUpperCase(Locale.ROOT);
        for (MallProductSort value : values()) {
            if (value.code.equals(normalized)) {
                return value;
            }
        }
        return null;
    }
}
