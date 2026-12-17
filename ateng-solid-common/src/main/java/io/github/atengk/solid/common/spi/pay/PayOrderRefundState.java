package io.github.atengk.solid.common.spi.pay;

/**
 * 支付订单正交退款聚合状态（不实现 {@code IBaseEnum}）。
 *
 * @author Ateng
 * @since 2026-12-17
 */
public enum PayOrderRefundState {

    /**
     * 无成功退款
     */
    NONE,

    /**
     * 部分退款成功
     */
    PARTIAL,

    /**
     * 全额退款成功
     */
    FULL
}
