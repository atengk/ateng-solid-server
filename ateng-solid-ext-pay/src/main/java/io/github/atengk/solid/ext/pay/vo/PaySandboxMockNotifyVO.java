package io.github.atengk.solid.ext.pay.vo;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.io.Serial;
import java.io.Serializable;

/**
 * 沙箱 {@code MOCK} 通道后端代签异步回调触发结果视图。
 *
 * @author Ateng
 * @since 2026-12-17
 */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class PaySandboxMockNotifyVO implements Serializable {

    @Serial
    private static final long serialVersionUID = 1L;

    private String payOrderNo;
    private String refundNo;
    private String eventType;
    private Integer notifyHttpStatus;
    private String notifyResponseBody;
    private String orderStatus;
    private String orderRefundStatus;
}
