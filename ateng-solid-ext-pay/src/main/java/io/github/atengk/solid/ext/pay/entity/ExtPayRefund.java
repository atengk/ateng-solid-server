package io.github.atengk.solid.ext.pay.entity;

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
 * 统一退款单台账实体（映射 {@code ext_pay_refund}）。
 *
 * @author Ateng
 * @since 2026-12-17
 */
@Getter
@Setter
@NoArgsConstructor
@ToString(callSuper = true)
@TableName("ext_pay_refund")
public class ExtPayRefund extends BaseFullEntity implements TenantAware<Long> {

    @Serial
    private static final long serialVersionUID = 1L;

    /**
     * 所属租户主键
     */
    private Long tenantId;

    /**
     * 平台全局唯一退款单号（外发 outRefundNo）
     */
    private String refundNo;

    /**
     * 调用方可选外部退款请求流水（同单幂等防重）
     */
    private String outRefundBizNo;

    /**
     * 关联支付单主键
     */
    private Long payOrderId;

    /**
     * 关联平台支付单号
     */
    private String payOrderNo;

    /**
     * 冗余商户主键
     */
    private Long merchantId;

    /**
     * 支付渠道类型（WECHAT_PAY / ALIPAY / MOCK）
     */
    private String channelType;

    /**
     * 本次退款金额（元）
     */
    private BigDecimal refundAmount;

    /**
     * 退款状态（PENDING / SUCCESS / FAILED）
     */
    private String status;

    /**
     * 退款原因说明
     */
    private String reason;

    /**
     * 渠道退款流水号
     */
    private String channelRefundNo;

    /**
     * 渠道返回的退款入账账户描述
     */
    private String userReceivedAccount;

    /**
     * 退款失败原因摘要
     */
    private String failReason;

    /**
     * 渠道确认退款成功时间
     */
    private LocalDateTime refundTime;
}
