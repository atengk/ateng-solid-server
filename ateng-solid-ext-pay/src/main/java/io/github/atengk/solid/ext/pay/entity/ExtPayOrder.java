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
 * 统一支付订单台账实体（映射 {@code ext_pay_order}）。
 *
 * @author Ateng
 * @since 2026-12-17
 */
@Getter
@Setter
@NoArgsConstructor
@ToString(callSuper = true)
@TableName("ext_pay_order")
public class ExtPayOrder extends BaseFullEntity implements TenantAware<Long> {

    @Serial
    private static final long serialVersionUID = 1L;

    /**
     * 所属租户主键
     */
    private Long tenantId;

    /**
     * 平台全局唯一支付单号（外发 outTradeNo）
     */
    private String payOrderNo;

    /**
     * 归属商户主键
     */
    private Long merchantId;

    /**
     * 商户编码冗余快照
     */
    private String merchantCode;

    /**
     * 支付渠道类型（WECHAT_PAY / ALIPAY / MOCK）
     */
    private String channelType;

    /**
     * 交易场景类型（NATIVE / JSAPI / H5 / APP / PC_PAGE）
     */
    private String tradeScene;

    /**
     * 上游业务域标签（沙箱试单固定 SANDBOX_TEST）
     */
    private String bizType;

    /**
     * 上游业务单据号（非唯一，允许关单后换渠道重试）
     */
    private String bizOrderNo;

    /**
     * 调用方显式幂等键
     */
    private String idempotencyKey;

    /**
     * 商品或订单标题
     */
    private String subject;

    /**
     * 订单描述
     */
    private String description;

    /**
     * 应付金额（元）
     */
    private BigDecimal totalAmount;

    /**
     * 实付确认金额（元）
     */
    private BigDecimal paidAmount;

    /**
     * 累计成功已退款金额（元）
     */
    private BigDecimal refundedAmount;

    /**
     * 币种（默认 CNY）
     */
    private String currency;

    /**
     * 订单主状态（WAITING / SUCCESS / CLOSED / EXPIRED）
     */
    private String status;

    /**
     * 正交退款聚合状态（NONE / PARTIAL / FULL）
     */
    private String refundStatus;

    /**
     * 渠道交易流水号
     */
    private String channelTradeNo;

    /**
     * 渠道返回买家脱敏标识
     */
    private String payerIdentity;

    /**
     * 前端调起支付所需凭据快照 JSON
     */
    private String payPayloadJson;

    /**
     * 透传附加数据
     */
    private String attach;

    /**
     * 下单客户端 IP
     */
    private String clientIp;

    /**
     * 本次实际外发回调地址快照
     */
    private String notifyUrl;

    /**
     * 是否管理台沙箱试单（0 正式，1 沙箱）
     */
    private Integer isSandboxTest;

    /**
     * 订单过期截止时间
     */
    private LocalDateTime expireTime;

    /**
     * 渠道支付成功时间
     */
    private LocalDateTime payTime;

    /**
     * 关单或过期关闭时间
     */
    private LocalDateTime closeTime;

    /**
     * 关闭或过期原因
     */
    private String closeReason;
}
