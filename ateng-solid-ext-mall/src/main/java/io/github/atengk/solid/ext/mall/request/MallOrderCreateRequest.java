package io.github.atengk.solid.ext.mall.request;

import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import lombok.Data;

import java.io.Serial;
import java.io.Serializable;
import java.math.BigDecimal;

/**
 * C 端提交订单请求参数（零前端传价，支持 {@code expectedPayAmount} 防跳价与 {@code clientOrderToken} 防重）。
 *
 * @author Ateng
 * @since 2026-12-25
 */
@Data
public class MallOrderCreateRequest implements Serializable {

    @Serial
    private static final long serialVersionUID = 1L;

    /**
     * 结算来源（CART / DIRECT_BUY）
     */
    @NotBlank(message = "结算来源不能为空")
    private String source;

    /**
     * 直购模式 SKU 主键（DIRECT_BUY 必填）
     */
    private Long skuId;

    /**
     * 直购模式购买数量（DIRECT_BUY 必填）
     */
    private Integer qty;

    /**
     * 本人收货地址主键
     */
    @NotNull(message = "收货地址不能为空")
    private Long addressId;

    /**
     * 预览期确认的预期应付总额（可选，与服务端实算不符抛 128023）
     */
    @DecimalMin(value = "0.00", message = "预期应付金额不能小于 0")
    private BigDecimal expectedPayAmount;

    /**
     * 客户端生成的下单防重令牌（可选，写入日志时已脱敏剔除）
     */
    @Size(max = 64, message = "下单防重令牌长度不能超过 64")
    private String clientOrderToken;

    /**
     * 买家留言
     */
    @Size(max = 255, message = "买家留言长度不能超过 255")
    private String buyerRemark;
}
