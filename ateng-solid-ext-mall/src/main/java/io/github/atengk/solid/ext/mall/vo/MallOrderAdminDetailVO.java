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
 * 后台商城订单详情视图对象（遵循 ADR-0007 返回明文收货手机号与不可变明细快照）。
 *
 * @author Ateng
 * @since 2026-12-25
 */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class MallOrderAdminDetailVO implements Serializable {

    @Serial
    private static final long serialVersionUID = 1L;

    private Long id;
    private String orderNo;
    private Long memberId;
    private MemberSummaryDTO member;
    private String status;
    private String afterSaleStatus;
    private BigDecimal goodsAmount;
    private BigDecimal freightAmount;
    private BigDecimal payAmount;
    private String receiverName;
    private String receiverPhone;
    private String receiverRegion;
    private String receiverAddress;
    private String buyerRemark;
    private String merchantRemark;
    private String payOrderNo;
    private String payChannel;
    private LocalDateTime payTime;
    private Integer payAnomaly;
    private LocalDateTime expireTime;
    private String shipCompany;
    private String shipNo;
    private LocalDateTime shipTime;
    private LocalDateTime receiveTime;
    private LocalDateTime closeTime;
    private String closeReason;
    private List<MallOrderItemVO> items;
    private List<MallOrderAfterSaleSummaryVO> afterSales;
    private LocalDateTime createTime;
    private LocalDateTime updateTime;
}
