package io.github.atengk.solid.common.spi.pay;

import java.io.Serial;
import java.io.Serializable;

/**
 * 非生产环境（或显式放行测试）确认 {@code MOCK} 渠道支付单的指令载体。
 *
 * @param tenantId   所属租户主键
 * @param payOrderNo 平台全局唯一支付单号
 * @param reason     模拟确认备注说明（可选）
 * @author Ateng
 * @since 2026-12-25
 */
public record PayMockConfirmCommand(
        Long tenantId,
        String payOrderNo,
        String reason
) implements Serializable {

    @Serial
    private static final long serialVersionUID = 1L;
}
