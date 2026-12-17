package io.github.atengk.solid.common.spi.pay;

import java.io.Serial;
import java.io.Serializable;

/**
 * 支付订单查询指令。
 *
 * @param tenantId        所属租户主键
 * @param payOrderNo      平台全局唯一支付单号
 * @param syncFromChannel 是否向第三方渠道主动同步最新状态
 * @author Ateng
 * @since 2026-12-17
 */
public record PayOrderQueryCommand(
        Long tenantId,
        String payOrderNo,
        boolean syncFromChannel
) implements Serializable {

    @Serial
    private static final long serialVersionUID = 1L;
}
