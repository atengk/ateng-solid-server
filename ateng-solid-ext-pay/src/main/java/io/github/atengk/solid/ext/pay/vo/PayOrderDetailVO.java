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
import java.util.Collections;
import java.util.List;

/**
 * 支付订单详情视图对象（含关联退款单列表与可退余额）。
 *
 * @author Ateng
 * @since 2026-12-17
 */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class PayOrderDetailVO implements Serializable {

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
    private String idempotencyKey;
    private String subject;
    private String description;
    @JsonSerialize(using = PayAmountStringSerializer.class)
    private BigDecimal totalAmount;
    @JsonSerialize(using = PayAmountStringSerializer.class)
    private BigDecimal paidAmount;
    @JsonSerialize(using = PayAmountStringSerializer.class)
    private BigDecimal refundedAmount;
    @JsonSerialize(using = PayAmountStringSerializer.class)
    private BigDecimal refundableAmount;
    private String currency;
    private String status;
    private String refundStatus;
    private String channelTradeNo;
    private String payerIdentity;
    private String payPayloadJson;
    private String attach;
    private String clientIp;
    private String notifyUrl;
    private Boolean sandboxTest;
    private LocalDateTime expireTime;
    private LocalDateTime payTime;
    private LocalDateTime closeTime;
    private String closeReason;
    private LocalDateTime createTime;
    private LocalDateTime updateTime;

    @Builder.Default
    private List<PayRefundItemVO> refunds = Collections.emptyList();
}
