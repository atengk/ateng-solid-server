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
 * 支付退款单台账视图对象。
 *
 * @author Ateng
 * @since 2026-12-17
 */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class PayRefundItemVO implements Serializable {

    @Serial
    private static final long serialVersionUID = 1L;

    private Long id;
    private String refundNo;
    private String outRefundBizNo;
    private Long payOrderId;
    private String payOrderNo;
    private Long merchantId;
    private String channelType;
    @JsonSerialize(using = PayAmountStringSerializer.class)
    private BigDecimal refundAmount;
    private String status;
    private String reason;
    private String channelRefundNo;
    private String userReceivedAccount;
    private String failReason;
    private LocalDateTime refundTime;
    private LocalDateTime createTime;
    private LocalDateTime updateTime;
}
