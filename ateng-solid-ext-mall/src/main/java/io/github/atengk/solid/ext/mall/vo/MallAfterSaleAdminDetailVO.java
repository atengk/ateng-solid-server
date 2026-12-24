package io.github.atengk.solid.ext.mall.vo;

import io.github.atengk.solid.ext.member.api.dto.MemberSummaryDTO;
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
 * 后台售后退款详情视图对象（含 2 小时 inline 预签名私有凭证与订单明文快照）。
 *
 * @author Ateng
 * @since 2026-12-25
 */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class MallAfterSaleAdminDetailVO implements Serializable {

    @Serial
    private static final long serialVersionUID = 1L;

    private Long id;
    private String afterSaleNo;
    private Long orderId;
    private String orderNo;
    private Long memberId;
    private MemberSummaryDTO member;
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
    private String outRefundBizNo;
    private Integer retrySeq;
    private String refundFailReason;
    private LocalDateTime refundTime;
    private String orderStatus;
    private String receiverName;
    private String receiverPhone;
    private String receiverRegion;
    private String receiverAddress;
    private String payOrderNo;
    private String payChannel;
    private LocalDateTime payTime;
    private String shipCompany;
    private String shipNo;
    private LocalDateTime shipTime;
    private LocalDateTime receiveTime;
    private List<MallOrderItemVO> items;
    private LocalDateTime createTime;
    private LocalDateTime updateTime;
}
