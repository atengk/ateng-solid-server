package io.github.atengk.solid.ext.mall.enums;

import lombok.Getter;
import lombok.RequiredArgsConstructor;

import java.util.Locale;

/**
 * 商城订单正交售后聚合状态枚举（独立于订单主状态）。
 *
 * @author Ateng
 * @since 2026-12-25
 */
@Getter
@RequiredArgsConstructor
public enum MallOrderAfterSaleStatus {

    /**
     * 无售后
     */
    NONE("NONE"),

    /**
     * 售后处理中
     */
    IN_PROGRESS("IN_PROGRESS"),

    /**
     * 已整单退款完成
     */
    REFUNDED("REFUNDED");

    private final String code;

    /**
     * 按编码忽略大小写解析枚举，未命中返回 {@code null}。
     *
     * @param raw 原始编码
     * @return 对应枚举或 {@code null}
     */
    public static MallOrderAfterSaleStatus fromCode(String raw) {
        if (raw == null || raw.isBlank()) {
            return null;
        }
        String normalized = raw.trim().toUpperCase(Locale.ROOT);
        for (MallOrderAfterSaleStatus value : values()) {
            if (value.code.equals(normalized)) {
                return value;
            }
        }
        return null;
    }
}
