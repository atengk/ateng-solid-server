package io.github.atengk.solid.ext.pay.request;

import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import lombok.Data;

import java.io.Serial;
import java.io.Serializable;
import java.math.BigDecimal;

/**
 * 管理台沙箱收银测试下单请求参数。
 *
 * @author Ateng
 * @since 2026-12-17
 */
@Data
public class PaySandboxOrderCreateRequest implements Serializable {

    @Serial
    private static final long serialVersionUID = 1L;

    /**
     * 目标启用态商户主键
     */
    @NotNull(message = "请选择支付商户")
    private Long merchantId;

    /**
     * 交易场景（NATIVE / JSAPI / H5 / APP / PC_PAGE）
     */
    @NotBlank(message = "交易场景不能为空")
    @Size(max = 32, message = "交易场景长度不能超过 32")
    private String tradeScene;

    /**
     * 试单金额（元；真实微信/支付宝渠道上限 1.00 元）
     */
    @NotNull(message = "试单金额不能为空")
    private BigDecimal amount;

    @Size(max = 128, message = "订单标题长度不能超过 128")
    private String subject;

    @Size(max = 256, message = "订单描述长度不能超过 256")
    private String description;

    @Size(max = 128, message = "openid 长度不能超过 128")
    private String openid;

    @Size(max = 128, message = "buyerId 长度不能超过 128")
    private String buyerId;

    @Size(max = 512, message = "returnUrl 长度不能超过 512")
    private String returnUrl;

    @Min(value = 5, message = "订单有效分钟数不能小于 5")
    @Max(value = 1440, message = "订单有效分钟数不能大于 1440")
    private Integer expireMinutes;
}
