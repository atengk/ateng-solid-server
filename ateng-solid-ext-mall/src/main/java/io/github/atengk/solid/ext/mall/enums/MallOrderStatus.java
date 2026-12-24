package io.github.atengk.solid.ext.mall.enums;

import lombok.Getter;
import lombok.RequiredArgsConstructor;

import java.util.List;
import java.util.Locale;

/**
 * 商城订单主状态枚举（五主态，与正交售后状态解耦）。
 *
 * @author Ateng
 * @since 2026-12-25
 */
@Getter
@RequiredArgsConstructor
public enum MallOrderStatus {

    /**
     * 待支付
     */
    PENDING_PAY("PENDING_PAY"),

    /**
     * 待发货
     */
    PENDING_SHIP("PENDING_SHIP"),

    /**
     * 已发货
     */
    SHIPPED("SHIPPED"),

    /**
     * 已完成
     */
    COMPLETED("COMPLETED"),

    /**
     * 已关闭
     */
    CLOSED("CLOSED");

    /**
     * 在途未终态订单状态集合（商品删前护栏复用）
     */
    public static final List<String> ACTIVE_STATUSES = List.of(
            PENDING_PAY.code,
            PENDING_SHIP.code,
            SHIPPED.code
    );

    private final String code;

    /**
     * 按编码忽略大小写解析枚举，未命中返回 {@code null}。
     *
     * @param raw 原始编码
     * @return 对应枚举或 {@code null}
     */
    public static MallOrderStatus fromCode(String raw) {
        if (raw == null || raw.isBlank()) {
            return null;
        }
        String normalized = raw.trim().toUpperCase(Locale.ROOT);
        for (MallOrderStatus value : values()) {
            if (value.code.equals(normalized)) {
                return value;
            }
        }
        return null;
    }
}
