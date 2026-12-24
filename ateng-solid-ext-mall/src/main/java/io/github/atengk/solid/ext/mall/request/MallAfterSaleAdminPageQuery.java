package io.github.atengk.solid.ext.mall.request;

import io.github.atengk.boot.core.model.PageQuery;
import jakarta.validation.constraints.Size;
import lombok.Data;
import lombok.EqualsAndHashCode;
import org.springframework.format.annotation.DateTimeFormat;

import java.io.Serial;
import java.time.LocalDateTime;

/**
 * 后台售后退款台账分页查询参数。
 *
 * @author Ateng
 * @since 2026-12-25
 */
@Data
@EqualsAndHashCode(callSuper = true)
public class MallAfterSaleAdminPageQuery extends PageQuery {

    @Serial
    private static final long serialVersionUID = 1L;

    /**
     * 售后单号前缀匹配
     */
    @Size(max = 64, message = "售后单号长度不能超过 64")
    private String afterSaleNo;

    /**
     * 订单号前缀匹配
     */
    @Size(max = 64, message = "订单号长度不能超过 64")
    private String orderNo;

    /**
     * 售后类型筛选（REFUND_ONLY / RETURN_REFUND）
     */
    @Size(max = 24, message = "售后类型长度不能超过 24")
    private String afterSaleType;

    /**
     * 售后状态筛选
     */
    @Size(max = 24, message = "售后状态长度不能超过 24")
    private String status;

    /**
     * 申请开始时间
     */
    @DateTimeFormat(pattern = "yyyy-MM-dd HH:mm:ss")
    private LocalDateTime createTimeStart;

    /**
     * 申请结束时间
     */
    @DateTimeFormat(pattern = "yyyy-MM-dd HH:mm:ss")
    private LocalDateTime createTimeEnd;
}
