package io.github.atengk.solid.common.spi.pay;

/**
 * 支付订单主生命周期状态（进入 {@code SUCCESS} 终态后不再被后续退款流程改写，不实现 {@code IBaseEnum}）。
 *
 * @author Ateng
 * @since 2026-12-17
 */
public enum PayOrderState {

    /**
     * 待支付
     */
    WAITING,

    /**
     * 支付成功终态
     */
    SUCCESS,

    /**
     * 已主动或异常关闭
     */
    CLOSED,

    /**
     * 支付超时自动关闭
     */
    EXPIRED
}
