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
 * C 端本人订单列表与详情统一视图对象（含收银能力位与最新售后摘要）。
 *
 * @author Ateng
 * @since 2026-12-25
 */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class MallOrderVO implements Serializable {

    @Serial
    private static final long serialVersionUID = 1L;

    private Long id;
    private String orderNo;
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
    private String payOrderNo;
    private String payChannel;
    private LocalDateTime payTime;
    private LocalDateTime expireTime;
    private String shipCompany;
    private String shipNo;
    private LocalDateTime shipTime;
    private LocalDateTime receiveTime;
    private LocalDateTime closeTime;
    private String closeReason;
    private LocalDateTime createTime;
    private boolean payAvailable;
    private boolean mockPayEnabled;
    @Builder.Default
    private List<String> availablePayChannels = List.of();
    private List<MallOrderItemVO> items;
    private MallOrderAfterSaleSummaryVO latestAfterSale;
}
