package io.github.atengk.solid.ext.pay.vo;

import com.fasterxml.jackson.databind.annotation.JsonSerialize;
import io.github.atengk.solid.ext.pay.support.PayAmountStringSerializer;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.io.Serial;
import java.io.Serializable;
import java.math.BigDecimal;
import java.time.LocalDateTime;

/**
 * 管理台沙箱收银试单响应视图对象。
 *
 * @author Ateng
 * @since 2026-12-17
 */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class PaySandboxOrderVO implements Serializable {

    @Serial
    private static final long serialVersionUID = 1L;

    private String payOrderNo;
    private String channelType;
    private String tradeScene;
    private String merchantCode;
    private String status;
    @JsonSerialize(using = PayAmountStringSerializer.class)
    private BigDecimal amount;
    private String qrCode;
    private String payUrl;
    private String formHtml;
    private String orderString;
    private String prepayId;
    private String jsapiParamsJson;
    private String appParamsJson;
    private LocalDateTime expireTime;
}
