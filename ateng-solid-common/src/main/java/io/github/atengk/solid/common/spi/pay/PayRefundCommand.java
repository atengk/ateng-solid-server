package io.github.atengk.solid.common.spi.pay;

import java.io.Serial;
import java.io.Serializable;
import java.math.BigDecimal;

/**
 * 发起原路退款指令（金额单位为元，小数位不超过 2 位）。
 *
 * @param tenantId       所属租户主键
 * @param payOrderNo     关联的平台支付单号
 * @param outRefundBizNo 调用方可选外部退款请求流水（用于同单幂等防重）
 * @param refundAmount   本次申请退款金额（元）
 * @param reason         退款原因说明
 * @author Ateng
 * @since 2026-12-17
 */
public record PayRefundCommand(
        Long tenantId,
        String payOrderNo,
        String outRefundBizNo,
        BigDecimal refundAmount,
        String reason
) implements Serializable {

    @Serial
    private static final long serialVersionUID = 1L;
}
