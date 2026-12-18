package io.github.atengk.solid.ext.pay.vo;

import com.fasterxml.jackson.databind.annotation.JsonSerialize;
import io.github.atengk.solid.ext.pay.support.PayAmountStringSerializer;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.io.Serial;
import java.io.Serializable;
import java.math.BigDecimal;
import java.time.LocalDateTime;

/**
 * 支付订单分页列表视图对象。
 *
 * @author Ateng
 * @since 2026-12-17
 */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class PayOrderPageItemVO implements Serializable {

    @Serial
    private static final long serialVersionUID = 1L;

    private Long id;
    private String payOrderNo;
    private Long merchantId;
    private String merchantCode;
    private String channelType;
    private String tradeScene;
    private String bizType;
    private String bizOrderNo;
    private String subject;
    @JsonSerialize(using = PayAmountStringSerializer.class)
    private BigDecimal totalAmount;
    @JsonSerialize(using = PayAmountStringSerializer.class)
    private BigDecimal paidAmount;
    @JsonSerialize(using = PayAmountStringSerializer.class)
    private BigDecimal refundedAmount;
    private String currency;
    private String status;
    private String refundStatus;
    private String channelTradeNo;
    private Boolean sandboxTest;
    private LocalDateTime expireTime;
    private LocalDateTime payTime;
    private LocalDateTime closeTime;
    private LocalDateTime createTime;
}
