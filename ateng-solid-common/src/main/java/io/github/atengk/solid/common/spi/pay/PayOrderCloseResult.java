package io.github.atengk.solid.common.spi.pay;

import java.io.Serial;
import java.io.Serializable;

/**
 * 关闭支付订单结果。
 *
 * @param available 支付扩展是否可用
 * @param closed    本次调用是否成功关单
 * @param status    执行后的订单主状态
 * @author Ateng
 * @since 2026-12-17
 */
public record PayOrderCloseResult(
        boolean available,
        boolean closed,
        PayOrderState status
) implements Serializable {

    @Serial
    private static final long serialVersionUID = 1L;

    /**
     * 构造扩展不可用时的占位返回结果。
     *
     * @return {@code available = false, closed = false} 的空结果
     */
    public static PayOrderCloseResult unavailable() {
        return new PayOrderCloseResult(false, false, null);
    }
}
