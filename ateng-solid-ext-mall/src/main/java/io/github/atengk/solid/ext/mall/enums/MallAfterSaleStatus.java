package io.github.atengk.solid.ext.mall.enums;

import lombok.Getter;
import lombok.RequiredArgsConstructor;

import java.util.List;
import java.util.Locale;

/**
 * 商城整单售后状态枚举。
 *
 * @author Ateng
 * @since 2026-12-25
 */
@Getter
@RequiredArgsConstructor
public enum MallAfterSaleStatus {

    /**
     * 已申请待审核
     */
    APPLIED("APPLIED"),

    /**
     * 审核通过待买家退货/商家收货
     */
    APPROVED("APPROVED"),

    /**
     * 已驳回
     */
    REJECTED("REJECTED"),

    /**
     * 原路退款处理中
     */
    REFUNDING("REFUNDING"),

    /**
     * 已退款完成
     */
    REFUNDED("REFUNDED"),

    /**
     * 买家已撤销
     */
    CANCELED("CANCELED");

    /**
     * 进行中售后状态集合（商品删前护栏复用）
     */
    public static final List<String> ACTIVE_STATUSES = List.of(
            APPLIED.code,
            APPROVED.code,
            REFUNDING.code
    );

    private final String code;

    /**
     * 按编码忽略大小写解析枚举，未命中返回 {@code null}。
     *
     * @param raw 原始编码
     * @return 对应枚举或 {@code null}
     */
    public static MallAfterSaleStatus fromCode(String raw) {
        if (raw == null || raw.isBlank()) {
            return null;
        }
        String normalized = raw.trim().toUpperCase(Locale.ROOT);
        for (MallAfterSaleStatus value : values()) {
            if (value.code.equals(normalized)) {
                return value;
            }
        }
        return null;
    }
}
