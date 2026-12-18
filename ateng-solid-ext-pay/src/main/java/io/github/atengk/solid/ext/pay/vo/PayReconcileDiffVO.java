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
 * 对账差异明细视图对象。
 *
 * @author Ateng
 * @since 2026-12-17
 */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class PayReconcileDiffVO implements Serializable {

    @Serial
    private static final long serialVersionUID = 1L;

    private Long id;
    private Long batchId;
    private Long merchantId;
    private String billDate;
    private String diffType;
    private String payOrderNo;
    private String refundNo;
    private String channelTradeNo;
    @JsonSerialize(using = PayAmountStringSerializer.class)
    private BigDecimal channelAmount;
    @JsonSerialize(using = PayAmountStringSerializer.class)
    private BigDecimal localAmount;
    private String channelState;
    private String localState;
    private String rawLineJson;
    private String handleStatus;
    private String handleRemark;
    private String handledBy;
    private LocalDateTime handledTime;
    private Boolean syncFixable;
    private LocalDateTime createTime;
}
