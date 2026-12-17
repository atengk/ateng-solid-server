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
 * 对账差异明细实体（映射 {@code ext_pay_reconcile_diff}）。
 *
 * @author Ateng
 * @since 2026-12-17
 */
@Getter
@Setter
@NoArgsConstructor
@ToString(callSuper = true)
@TableName("ext_pay_reconcile_diff")
public class ExtPayReconcileDiff extends BaseFullEntity implements TenantAware<Long> {

    @Serial
    private static final long serialVersionUID = 1L;

    /**
     * 所属租户主键
     */
    private Long tenantId;

    /**
     * 关联对账批次主键
     */
    private Long batchId;

    /**
     * 商户主键
     */
    private Long merchantId;

    /**
     * 对账日期（yyyy-MM-dd）
     */
    private String billDate;

    /**
     * 差异类型（CHANNEL_ONLY / LOCAL_ONLY / AMOUNT_MISMATCH / STATUS_MISMATCH / REFUND_MISMATCH）
     */
    private String diffType;

    /**
     * 平台支付单号
     */
    private String payOrderNo;

    /**
     * 平台退款单号
     */
    private String refundNo;

    /**
     * 渠道交易流水号
     */
    private String channelTradeNo;

    /**
     * 渠道金额（元）
     */
    private BigDecimal channelAmount;

    /**
     * 本地金额（元）
     */
    private BigDecimal localAmount;

    /**
     * 渠道状态
     */
    private String channelState;

    /**
     * 本地状态
     */
    private String localState;

    /**
     * 渠道原始行快照 JSON
     */
    private String rawLineJson;

    /**
     * 处置状态（PENDING / AUTO_FIXED / HANDLED / IGNORED）
     */
    private String handleStatus;

    /**
     * 人工处理/忽略备注或自动补账记录
     */
    private String handleRemark;

    /**
     * 处置人
     */
    private String handledBy;

    /**
     * 处置时间
     */
    private LocalDateTime handledTime;
}
