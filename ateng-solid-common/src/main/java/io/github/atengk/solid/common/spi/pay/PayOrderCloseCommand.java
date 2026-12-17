package io.github.atengk.solid.common.spi.pay;

import java.io.Serial;
import java.io.Serializable;

/**
 * 关闭支付订单指令。
 *
 * @param tenantId   所属租户主键
 * @param payOrderNo 平台全局唯一支付单号
 * @param reason     关单原因说明
 * @author Ateng
 * @since 2026-12-17
 */
public record PayOrderCloseCommand(
        Long tenantId,
        String payOrderNo,
        String reason
) implements Serializable {

    @Serial
    private static final long serialVersionUID = 1L;
}
