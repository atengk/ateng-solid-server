package io.github.atengk.solid.common.spi.pay;

import java.io.Serial;
import java.io.Serializable;

/**
 * 非生产环境 {@code MOCK} 渠道模拟确认支付结果载体。
 *
 * @param available 支付扩展是否可用（停用或裁剪态为 {@code false}）
 * @param confirmed 本次调用是否实际推进为支付成功态
 * @param status    最新支付订单主状态
 * @param message   处理结果说明
 * @author Ateng
 * @since 2026-12-25
 */
public record PayMockConfirmResult(
        boolean available,
        boolean confirmed,
        PayOrderState status,
        String message
) implements Serializable {

    @Serial
    private static final long serialVersionUID = 1L;

    /**
     * 构造支付扩展不可用时的占位返回结果。
     *
     * @return {@code available = false} 的不可用结果
     */
    public static PayMockConfirmResult unavailable() {
        return new PayMockConfirmResult(false, false, null, "支付服务未启用");
    }
}
