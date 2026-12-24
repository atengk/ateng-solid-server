package io.github.atengk.solid.ext.mall.request;

import io.github.atengk.boot.core.model.PageQuery;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.Size;
import lombok.Data;
import lombok.EqualsAndHashCode;
import org.springframework.format.annotation.DateTimeFormat;

import java.io.Serial;
import java.time.LocalDateTime;

/**
 * 后台商城订单分页查询参数（收货手机号经确定性加密仅支持精确 11 位匹配）。
 *
 * @author Ateng
 * @since 2026-12-25
 */
@Data
@EqualsAndHashCode(callSuper = true)
public class MallOrderAdminPageQuery extends PageQuery {

    @Serial
    private static final long serialVersionUID = 1L;

    /**
     * 商城订单号精确或前缀匹配
     */
    @Size(max = 64, message = "订单号长度不能超过 64")
    private String orderNo;

    /**
     * 订单主状态（PENDING_PAY / PENDING_SHIP / SHIPPED / COMPLETED / CLOSED）
     */
    @Size(max = 24, message = "订单状态长度不能超过 24")
    private String status;

    /**
     * 正交售后状态（NONE / IN_PROGRESS / REFUNDED）
     */
    @Size(max = 24, message = "售后状态长度不能超过 24")
    private String afterSaleStatus;

    /**
     * 迟到支付异常标记（0正常 1需人工核退）
     */
    @Min(value = 0, message = "异常标记只能为 0 或 1")
    @Max(value = 1, message = "异常标记只能为 0 或 1")
    private Integer payAnomaly;

    /**
     * 完整 11 位收货手机号（确定性加密列精确等值匹配）
     */
    @Size(max = 20, message = "收货手机号长度不能超过 20")
    private String receiverPhone;

    /**
     * 下单开始时间
     */
    @DateTimeFormat(pattern = "yyyy-MM-dd HH:mm:ss")
    private LocalDateTime createTimeStart;

    /**
     * 下单结束时间
     */
    @DateTimeFormat(pattern = "yyyy-MM-dd HH:mm:ss")
    private LocalDateTime createTimeEnd;
}
