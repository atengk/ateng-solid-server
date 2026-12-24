package io.github.atengk.solid.ext.mall.request;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import lombok.AllArgsConstructor;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.io.Serial;
import java.io.Serializable;

/**
 * C 端发起或重拉订单支付请求参数。
 *
 * @author Ateng
 * @since 2026-12-25
 */
@Data
@NoArgsConstructor
@AllArgsConstructor
public class MallOrderPayRequest implements Serializable {

    @Serial
    private static final long serialVersionUID = 1L;

    /**
     * 支付渠道（WECHAT_PAY / MOCK / ALIPAY）
     */
    @NotBlank(message = "支付渠道不能为空")
    private String channel;

    /**
     * 交易场景（可选：JSAPI / H5 / NATIVE / APP / PC_PAGE）
     */
    private String tradeScene;

    /**
     * 微信小程序 AppID（可选，请求头 X-Mp-App-Id 优先）
     */
    @Size(max = 64, message = "AppID 长度不能超过 64")
    private String appId;

    /**
     * H5 或网页支付完成后回跳地址（可选）
     */
    @Size(max = 512, message = "回跳地址长度不能超过 512")
    private String returnUrl;
}
