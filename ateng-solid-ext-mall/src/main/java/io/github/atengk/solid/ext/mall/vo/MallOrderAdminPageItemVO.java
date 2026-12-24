package io.github.atengk.solid.ext.mall.vo;

import io.github.atengk.boot.core.annotation.FieldSensitive;
import io.github.atengk.boot.core.enums.SensitiveType;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.io.Serial;
import java.io.Serializable;
import java.math.BigDecimal;
import java.time.LocalDateTime;

/**
 * 后台商城订单分页列表行视图对象（收货手机号经 {@link FieldSensitive} 动态脱敏）。
 *
 * @author Ateng
 * @since 2026-12-25
 */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class MallOrderAdminPageItemVO implements Serializable {

    @Serial
    private static final long serialVersionUID = 1L;

    private Long id;
    private String orderNo;
    private Long memberId;
    private String memberNo;
    private String memberNickname;
    private String status;
    private String afterSaleStatus;
    private BigDecimal goodsAmount;
    private BigDecimal freightAmount;
    private BigDecimal payAmount;
    private String receiverName;

    @FieldSensitive(SensitiveType.MOBILE_PHONE)
    private String receiverPhone;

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
    private String merchantRemark;
    private Integer itemCount;
    private String firstItemName;
    private String firstItemImageUrl;
    private LocalDateTime createTime;
}
