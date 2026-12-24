package io.github.atengk.solid.ext.mall.vo;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.io.Serial;
import java.io.Serializable;
import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.List;

/**
 * C 端本人售后申请单列表与详情视图对象（含 2 小时 inline 预签名私有凭证地址）。
 *
 * @author Ateng
 * @since 2026-12-25
 */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class MallAfterSaleVO implements Serializable {

    @Serial
    private static final long serialVersionUID = 1L;

    private Long id;
    private String afterSaleNo;
    private Long orderId;
    private String orderNo;
    private String afterSaleType;
    private String status;
    private BigDecimal refundAmount;
    private String reason;
    private String description;
    private List<String> evidenceKeys;
    private List<String> evidenceUrls;
    private String returnInstructions;
    private String returnCompany;
    private String returnNo;
    private String auditRemark;
    private LocalDateTime auditTime;
    private String payRefundNo;
    private String refundFailReason;
    private LocalDateTime refundTime;
    private LocalDateTime createTime;
    private LocalDateTime updateTime;
    private List<MallOrderItemVO> items;
}
