package io.github.atengk.solid.ext.pay.request;

import io.github.atengk.boot.core.model.PageQuery;
import jakarta.validation.constraints.Size;
import lombok.Data;
import lombok.EqualsAndHashCode;
import org.springframework.format.annotation.DateTimeFormat;

import java.io.Serial;
import java.time.LocalDateTime;

/**
 * 异步回调通知日志分页查询参数。
 *
 * @author Ateng
 * @since 2026-12-17
 */
@Data
@EqualsAndHashCode(callSuper = true)
public class PayNotifyLogPageQuery extends PageQuery {

    @Serial
    private static final long serialVersionUID = 1L;

    @Size(max = 64, message = "平台支付单号长度不能超过 64")
    private String payOrderNo;

    @Size(max = 64, message = "平台退款单号长度不能超过 64")
    private String refundNo;

    private Long merchantId;

    @Size(max = 32, message = "渠道类型长度不能超过 32")
    private String channelType;

    @Size(max = 32, message = "事件类型长度不能超过 32")
    private String notifyEventType;

    @Size(max = 32, message = "验签状态长度不能超过 32")
    private String verifyStatus;

    @Size(max = 32, message = "处理状态长度不能超过 32")
    private String processStatus;

    @DateTimeFormat(pattern = "yyyy-MM-dd HH:mm:ss")
    private LocalDateTime createTimeStart;

    @DateTimeFormat(pattern = "yyyy-MM-dd HH:mm:ss")
    private LocalDateTime createTimeEnd;
}
