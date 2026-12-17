package io.github.atengk.solid.ext.pay.request;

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
 * 支付订单台账分页查询参数。
 *
 * @author Ateng
 * @since 2026-12-17
 */
@Data
@EqualsAndHashCode(callSuper = true)
public class PayOrderPageQuery extends PageQuery {

    @Serial
    private static final long serialVersionUID = 1L;

    @Size(max = 64, message = "平台支付单号长度不能超过 64")
    private String payOrderNo;

    @Size(max = 64, message = "业务类型长度不能超过 64")
    private String bizType;

    @Size(max = 128, message = "业务订单号长度不能超过 128")
    private String bizOrderNo;

    @Size(max = 32, message = "渠道类型长度不能超过 32")
    private String channelType;

    private Long merchantId;

    @Size(max = 64, message = "商户编码长度不能超过 64")
    private String merchantCode;

    @Size(max = 32, message = "订单状态长度不能超过 32")
    private String status;

    @Size(max = 32, message = "退款状态长度不能超过 32")
    private String refundStatus;

    @Min(value = 0, message = "沙箱标志只能为 0 或 1")
    @Max(value = 1, message = "沙箱标志只能为 0 或 1")
    private Integer isSandboxTest;

    @DateTimeFormat(pattern = "yyyy-MM-dd HH:mm:ss")
    private LocalDateTime createTimeStart;

    @DateTimeFormat(pattern = "yyyy-MM-dd HH:mm:ss")
    private LocalDateTime createTimeEnd;
}
