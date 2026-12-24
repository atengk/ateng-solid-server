package io.github.atengk.solid.ext.mall.vo;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.io.Serial;
import java.io.Serializable;
import java.math.BigDecimal;
import java.time.LocalDateTime;

/**
 * 后台售后退款分页列表行视图对象。
 *
 * @author Ateng
 * @since 2026-12-25
 */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class MallAfterSaleAdminPageItemVO implements Serializable {

    @Serial
    private static final long serialVersionUID = 1L;

    private Long id;
    private String afterSaleNo;
    private Long orderId;
    private String orderNo;
    private Long memberId;
    private String memberNo;
    private String memberNickname;
    private String afterSaleType;
    private String status;
    private BigDecimal refundAmount;
    private String reason;
    private String returnCompany;
    private String returnNo;
    private String payRefundNo;
    private Integer retrySeq;
    private String refundFailReason;
    private LocalDateTime auditTime;
    private LocalDateTime refundTime;
    private LocalDateTime createTime;
}
