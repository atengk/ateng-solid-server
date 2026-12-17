package io.github.atengk.solid.common.spi.pay;

/**
 * 单笔退款单生命周期状态（不实现 {@code IBaseEnum}）。
 *
 * @author Ateng
 * @since 2026-12-17
 */
public enum PayRefundState {

    /**
     * 退款处理中
     */
    PENDING,

    /**
     * 退款成功
     */
    SUCCESS,

    /**
     * 退款失败
     */
    FAILED
}
