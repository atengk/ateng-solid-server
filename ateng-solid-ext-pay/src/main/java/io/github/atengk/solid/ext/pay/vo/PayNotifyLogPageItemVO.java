package io.github.atengk.solid.ext.pay.vo;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.io.Serial;
import java.io.Serializable;
import java.time.LocalDateTime;

/**
 * 异步回调通知日志分页列表视图对象。
 *
 * @author Ateng
 * @since 2026-12-17
 */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class PayNotifyLogPageItemVO implements Serializable {

    @Serial
    private static final long serialVersionUID = 1L;

    private Long id;
    private Long merchantId;
    private String merchantCode;
    private String channelType;
    private String notifyTokenMasked;
    private String notifyEventType;
    private String payOrderNo;
    private String refundNo;
    private String channelTradeNo;
    private String verifyStatus;
    private String processStatus;
    private Integer httpStatus;
    private String clientIp;
    private String errorMessage;
    private Long durationMs;
    private Integer replayCount;
    private Boolean replayable;
    private LocalDateTime createTime;
}
