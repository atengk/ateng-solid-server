package io.github.atengk.solid.ext.pay.request;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import lombok.Data;

import java.io.Serial;
import java.io.Serializable;
import java.math.BigDecimal;

/**
 * 沙箱 {@code MOCK} 通道后端代签异步回调触发请求参数。
 *
 * @author Ateng
 * @since 2026-12-17
 */
@Data
public class PaySandboxMockNotifyRequest implements Serializable {

    @Serial
    private static final long serialVersionUID = 1L;

    /**
     * 目标 {@code MOCK} 支付单号
     */
    @NotBlank(message = "平台支付单号不能为空")
    @Size(max = 64, message = "平台支付单号长度不能超过 64")
    private String payOrderNo;

    /**
     * 模拟事件类型：{@code PAYMENT} / {@code ORDER_CLOSED} / {@code REFUND}
     */
    @NotBlank(message = "模拟事件类型不能为空")
    @Size(max = 32, message = "模拟事件类型长度不能超过 32")
    private String eventType;

    /**
     * 可选平台退款单号（仅 {@code REFUND} 事件使用；留空时自动预创建待退单）
     */
    @Size(max = 64, message = "平台退款单号长度不能超过 64")
    private String refundNo;

    /**
     * 可选模拟退款金额（元；留空时取剩余全部可退金额）
     */
    private BigDecimal refundAmount;

    /**
     * 关单或退款原因
     */
    @Size(max = 256, message = "原因长度不能超过 256")
    private String reason;
}
