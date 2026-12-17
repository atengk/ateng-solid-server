package io.github.atengk.solid.common.spi.pay;

import java.io.Serial;
import java.io.Serializable;

/**
 * 退款单查询指令。
 *
 * @param tenantId        所属租户主键
 * @param refundNo        平台全局唯一退款单号
 * @param syncFromChannel 是否向第三方渠道主动同步最新退款终态
 * @author Ateng
 * @since 2026-12-17
 */
public record PayRefundQueryCommand(
        Long tenantId,
        String refundNo,
        boolean syncFromChannel
) implements Serializable {

    @Serial
    private static final long serialVersionUID = 1L;
}
