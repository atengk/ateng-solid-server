package io.github.atengk.solid.ext.mall.entity;

import com.baomidou.mybatisplus.annotation.TableField;
import com.baomidou.mybatisplus.annotation.TableName;
import io.github.atengk.boot.mybatisplus.annotation.FieldEncrypt;
import io.github.atengk.boot.mybatisplus.entity.BaseFullEntity;
import io.github.atengk.boot.mybatisplus.entity.TenantAware;
import io.github.atengk.boot.mybatisplus.handler.DeterministicEncryptTypeHandler;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;
import lombok.ToString;

import java.io.Serial;
import java.math.BigDecimal;
import java.time.LocalDateTime;

/**
 * 商城订单主表实体（映射 {@code ext_mall_order}，维护五项主态与正交 {@code after_sale_status}，收货手机号确定性加密）。
 *
 * @author Ateng
 * @since 2026-12-25
 */
@Getter
@Setter
@NoArgsConstructor
@ToString(callSuper = true, exclude = {"receiverPhone"})
@TableName(value = "ext_mall_order", autoResultMap = true)
public class ExtMallOrder extends BaseFullEntity implements TenantAware<Long> {

    @Serial
    private static final long serialVersionUID = 1L;

    /**
     * 所属租户主键ID
     */
    private Long tenantId;

    /**
     * 全局唯一商城订单号（MO + 雪花ID）
     */
    private String orderNo;

    /**
     * 下单会员主键ID
     */
    private Long memberId;

    /**
     * 订单主状态（PENDING_PAY / PENDING_SHIP / SHIPPED / COMPLETED / CLOSED）
     */
    private String status;

    /**
     * 正交售后状态（NONE / IN_PROGRESS / REFUNDED）
     */
    private String afterSaleStatus;

    /**
     * 商品总金额（元）
     */
    private BigDecimal goodsAmount;

    /**
     * 运费金额（首期固定 0.00 默认包邮）
     */
    private BigDecimal freightAmount;

    /**
     * 应付/实付总金额（元）
     */
    private BigDecimal payAmount;

    /**
     * 收货人姓名快照
     */
    private String receiverName;

    /**
     * 收货手机号快照（DeterministicEncryptTypeHandler 确定性加密，支持精确检索）
     */
    @FieldEncrypt(deterministic = true)
    @TableField(typeHandler = DeterministicEncryptTypeHandler.class)
    private String receiverPhone;

    /**
     * 省市区拼接快照
     */
    private String receiverRegion;

    /**
     * 详细地址快照
     */
    private String receiverAddress;

    /**
     * 买家留言
     */
    private String buyerRemark;

    /**
     * 后台商家备注
     */
    private String merchantRemark;

    /**
     * 当前关联 ext_pay 支付单号
     */
    private String payOrderNo;

    /**
     * 支付渠道（WECHAT_PAY / MOCK 等）
     */
    private String payChannel;

    /**
     * 支付成功时间
     */
    private LocalDateTime payTime;

    /**
     * 极端迟到支付异常标记（0正常 1需人工核退）
     */
    private Integer payAnomaly;

    /**
     * 未支付自动关单截止时间
     */
    private LocalDateTime expireTime;

    /**
     * 物流公司名称
     */
    private String shipCompany;

    /**
     * 物流运单号
     */
    private String shipNo;

    /**
     * 商家发货时间
     */
    private LocalDateTime shipTime;

    /**
     * 确认收货完成时间
     */
    private LocalDateTime receiveTime;

    /**
     * 订单关闭时间
     */
    private LocalDateTime closeTime;

    /**
     * 关单原因（取消 / 超时 / 售后退款完成）
     */
    private String closeReason;
}
