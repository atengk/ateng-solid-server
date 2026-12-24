package io.github.atengk.solid.ext.mall.entity;

import com.baomidou.mybatisplus.annotation.TableName;
import io.github.atengk.boot.mybatisplus.entity.BaseFullEntity;
import io.github.atengk.boot.mybatisplus.entity.TenantAware;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;
import lombok.ToString;

import java.io.Serial;
import java.math.BigDecimal;
import java.time.LocalDateTime;

/**
 * 商城整单售后退款台账实体（映射 {@code ext_mall_after_sale}）。
 *
 * @author Ateng
 * @since 2026-12-25
 */
@Getter
@Setter
@NoArgsConstructor
@ToString(callSuper = true)
@TableName("ext_mall_after_sale")
public class ExtMallAfterSale extends BaseFullEntity implements TenantAware<Long> {

    @Serial
    private static final long serialVersionUID = 1L;

    /**
     * 所属租户主键ID
     */
    private Long tenantId;

    /**
     * 全局唯一售后单号（MA + 雪花ID）
     */
    private String afterSaleNo;

    /**
     * 关联商城订单主键ID
     */
    private Long orderId;

    /**
     * 关联商城订单号
     */
    private String orderNo;

    /**
     * 申请会员主键ID
     */
    private Long memberId;

    /**
     * 售后类型（REFUND_ONLY / RETURN_REFUND）
     */
    private String afterSaleType;

    /**
     * 售后状态（APPLIED / APPROVED / REJECTED / REFUNDING / REFUNDED / CANCELED）
     */
    private String status;

    /**
     * 整单申请退款金额（元）
     */
    private BigDecimal refundAmount;

    /**
     * 申请原因
     */
    private String reason;

    /**
     * 补充说明
     */
    private String description;

    /**
     * 私有凭证图对象键数组 JSON（最多 6 张）
     */
    private String evidenceJson;

    /**
     * 商家退货收件地址与寄回说明
     */
    private String returnInstructions;

    /**
     * 买家回填退货物流公司
     */
    private String returnCompany;

    /**
     * 买家回填退货物流单号
     */
    private String returnNo;

    /**
     * 商家审核意见或驳回原因
     */
    private String auditRemark;

    /**
     * 审核时间
     */
    private LocalDateTime auditTime;

    /**
     * 关联 ext_pay 退款单号
     */
    private String payRefundNo;

    /**
     * 当前重试幂等流水号（{afterSaleNo}-R{retrySeq}）
     */
    private String outRefundBizNo;

    /**
     * 退款发起重试序号
     */
    private Integer retrySeq;

    /**
     * 退款失败原因摘要
     */
    private String refundFailReason;

    /**
     * 退款完成时间
     */
    private LocalDateTime refundTime;
}
