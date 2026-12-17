package io.github.atengk.solid.ext.pay.entity;

import com.baomidou.mybatisplus.annotation.FieldFill;
import com.baomidou.mybatisplus.annotation.TableField;
import com.baomidou.mybatisplus.annotation.TableName;
import io.github.atengk.boot.mybatisplus.entity.BaseIdEntity;
import io.github.atengk.boot.mybatisplus.entity.TenantAware;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;
import lombok.ToString;

import java.io.Serial;
import java.math.BigDecimal;
import java.time.LocalDateTime;

/**
 * 日终对账不可变批次实体（映射 {@code ext_pay_reconcile_batch}，无软删列）。
 *
 * @author Ateng
 * @since 2026-12-17
 */
@Getter
@Setter
@NoArgsConstructor
@ToString(callSuper = true)
@TableName("ext_pay_reconcile_batch")
public class ExtPayReconcileBatch extends BaseIdEntity implements TenantAware<Long> {

    @Serial
    private static final long serialVersionUID = 1L;

    /**
     * 所属租户主键
     */
    private Long tenantId;

    /**
     * 全局唯一对账批次号
     */
    private String batchNo;

    /**
     * 所属商户主键
     */
    private Long merchantId;

    /**
     * 商户编码冗余
     */
    private String merchantCode;

    /**
     * 支付渠道类型
     */
    private String channelType;

    /**
     * 对账日期（yyyy-MM-dd）
     */
    private String billDate;

    /**
     * 账单类型（ALL / SUCCESS / REFUND）
     */
    private String billType;

    /**
     * 来源方式（CHANNEL_DOWNLOAD / MOCK_GENERATE / MANUAL_UPLOAD）
     */
    private String sourceMode;

    /**
     * 是否同商户同日期同类型最新批次（0 否，1 是）
     */
    private Integer isLatest;

    /**
     * 批次状态（RUNNING / MATCHED / HAS_DIFF / FAILED）
     */
    private String status;

    /**
     * 渠道汇总笔数
     */
    private Integer channelTotalCount;

    /**
     * 渠道汇总支付金额（元）
     */
    private BigDecimal channelTotalAmount;

    /**
     * 渠道汇总退款金额（元）
     */
    private BigDecimal channelRefundAmount;

    /**
     * 本地汇总笔数
     */
    private Integer localTotalCount;

    /**
     * 本地汇总支付金额（元）
     */
    private BigDecimal localTotalAmount;

    /**
     * 本地汇总退款金额（元）
     */
    private BigDecimal localRefundAmount;

    /**
     * 差异总数
     */
    private Integer diffCount;

    /**
     * 未决差异数
     */
    private Integer unresolvedDiffCount;

    /**
     * 异常摘要
     */
    private String errorMessage;

    /**
     * 创建人
     */
    @TableField(fill = FieldFill.INSERT)
    private String createBy;

    /**
     * 创建时间
     */
    @TableField(fill = FieldFill.INSERT)
    private LocalDateTime createTime;

    /**
     * 完成时间
     */
    private LocalDateTime finishTime;
}
