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
 * 日终对账不可变批次视图对象。
 *
 * @author Ateng
 * @since 2026-12-17
 */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class PayReconcileBatchVO implements Serializable {

    @Serial
    private static final long serialVersionUID = 1L;

    private Long id;
    private String batchNo;
    private Long merchantId;
    private String merchantCode;
    private String channelType;
    private String billDate;
    private String billType;
    private String sourceMode;
    private Boolean latest;
    private String status;
    private Integer channelTotalCount;
    @JsonSerialize(using = PayAmountStringSerializer.class)
    private BigDecimal channelTotalAmount;
    @JsonSerialize(using = PayAmountStringSerializer.class)
    private BigDecimal channelRefundAmount;
    private Integer localTotalCount;
    @JsonSerialize(using = PayAmountStringSerializer.class)
    private BigDecimal localTotalAmount;
    @JsonSerialize(using = PayAmountStringSerializer.class)
    private BigDecimal localRefundAmount;
    private Integer diffCount;
    private Integer unresolvedDiffCount;
    private String errorMessage;
    private String createBy;
    private LocalDateTime createTime;
    private LocalDateTime finishTime;
}
