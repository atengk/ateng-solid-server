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
import java.time.LocalDateTime;

/**
 * 异步回调通知只读日志实体（映射 {@code ext_pay_notify_log}，无软删列）。
 *
 * @author Ateng
 * @since 2026-12-17
 */
@Getter
@Setter
@NoArgsConstructor
@ToString(callSuper = true)
@TableName("ext_pay_notify_log")
public class ExtPayNotifyLog extends BaseIdEntity implements TenantAware<Long> {

    @Serial
    private static final long serialVersionUID = 1L;

    /**
     * 所属租户主键（令牌/租户无效拒收记 0）
     */
    private Long tenantId;

    /**
     * 命中商户主键（未知令牌为 null）
     */
    private Long merchantId;

    /**
     * 商户编码冗余
     */
    private String merchantCode;

    /**
     * 入站渠道标识
     */
    private String channelType;

    /**
     * 入站回调防伪令牌脱敏摘要
     */
    private String notifyToken;

    /**
     * 通知事件类型（PAYMENT / REFUND / ORDER_CLOSED / UNKNOWN）
     */
    private String notifyEventType;

    /**
     * 解析出的平台订单号
     */
    private String payOrderNo;

    /**
     * 解析出的平台退款单号
     */
    private String refundNo;

    /**
     * 渠道交易号
     */
    private String channelTradeNo;

    /**
     * 验签状态（VERIFIED / VERIFY_FAILED / REJECTED）
     */
    private String verifyStatus;

    /**
     * 处理状态（PROCESSED / IGNORED_DUPLICATE / FAILED）
     */
    private String processStatus;

    /**
     * 返回给渠道的 HTTP 状态码
     */
    private Integer httpStatus;

    /**
     * 来源 IP
     */
    private String clientIp;

    /**
     * 白名单请求头 JSON
     */
    private String headersJson;

    /**
     * 原始入站回调报文截断快照（<= 16KB）
     */
    private String requestBody;

    /**
     * 向渠道返回的应答报文
     */
    private String responseBody;

    /**
     * 失败或验签拒止摘要
     */
    private String errorMessage;

    /**
     * 处理耗时（毫秒）
     */
    private Long durationMs;

    /**
     * 人工重放次数
     */
    private Integer replayCount;

    /**
     * 记录创建时间
     */
    @TableField(fill = FieldFill.INSERT)
    private LocalDateTime createTime;
}
