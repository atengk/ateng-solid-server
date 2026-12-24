package io.github.atengk.solid.ext.mall.enums;

import lombok.Getter;
import lombok.RequiredArgsConstructor;

import java.util.Locale;

/**
 * 商城整单售后类型枚举。
 *
 * @author Ateng
 * @since 2026-12-25
 */
@Getter
@RequiredArgsConstructor
public enum MallAfterSaleType {

    /**
     * 整单仅退款（仅限 PENDING_SHIP 待发货订单，退款成功后自动原子回补库存）
     */
    REFUND_ONLY("REFUND_ONLY"),

    /**
     * 整单退货退款（仅限 SHIPPED 或售后窗口内 COMPLETED 订单，退款成功后不自动回补库存）
     */
    RETURN_REFUND("RETURN_REFUND");

    private final String code;

    /**
     * 按编码忽略大小写解析枚举，未命中返回 {@code null}。
     *
     * @param raw 原始编码
     * @return 对应枚举或 {@code null}
     */
    public static MallAfterSaleType fromCode(String raw) {
        if (raw == null || raw.isBlank()) {
            return null;
        }
        String normalized = raw.trim().toUpperCase(Locale.ROOT);
        for (MallAfterSaleType value : values()) {
            if (value.code.equals(normalized)) {
                return value;
            }
        }
        return null;
    }
}
