package io.github.atengk.solid.ext.mall.vo;

import io.github.atengk.solid.common.spi.pay.PayOrderState;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.io.Serial;
import java.io.Serializable;

/**
 * C 端非生产模拟确认支付结果视图对象。
 *
 * @author Ateng
 * @since 2026-12-25
 */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class MallMockPayResultVO implements Serializable {

    @Serial
    private static final long serialVersionUID = 1L;

    private String orderNo;
    private String payOrderNo;
    private boolean confirmed;
    private String orderStatus;
    private PayOrderState payStatus;
    private String message;
}
