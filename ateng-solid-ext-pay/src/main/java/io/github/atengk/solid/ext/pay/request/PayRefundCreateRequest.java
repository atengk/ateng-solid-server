package io.github.atengk.solid.ext.pay.request;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import lombok.Data;

import java.io.Serial;
import java.io.Serializable;
import java.math.BigDecimal;

/**
 * 管理端发起原路退款请求参数。
 *
 * @author Ateng
 * @since 2026-12-17
 */
@Data
public class PayRefundCreateRequest implements Serializable {

    @Serial
    private static final long serialVersionUID = 1L;

    /**
     * 目标平台支付单号
     */
    @NotBlank(message = "平台支付单号不能为空")
    @Size(max = 64, message = "平台支付单号长度不能超过 64")
    private String payOrderNo;

    /**
     * 本次申请退款金额（元，大于 0 且不超过 2 位小数）
     */
    @NotNull(message = "退款金额不能为空")
    private BigDecimal refundAmount;

    /**
     * 可选外部退款幂等流水号
     */
    @Size(max = 128, message = "外部退款幂等流水号长度不能超过 128")
    private String outRefundBizNo;

    /**
     * 退款原因说明
     */
    @Size(max = 256, message = "退款原因长度不能超过 256")
    private String reason;
}
