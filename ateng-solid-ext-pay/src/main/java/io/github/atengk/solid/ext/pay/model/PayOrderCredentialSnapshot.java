package io.github.atengk.solid.ext.pay.model;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.io.Serial;
import java.io.Serializable;

/**
 * 收单渠道返回的调起支付凭据快照模型（序列化落库至 {@code ext_pay_order.pay_payload_json}）。
 *
 * @author Ateng
 * @since 2026-12-17
 */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class PayOrderCredentialSnapshot implements Serializable {

    @Serial
    private static final long serialVersionUID = 1L;

    /**
     * 扫码支付二维码内容
     */
    private String qrCode;

    /**
     * H5 或收银台跳转 URL
     */
    private String payUrl;

    /**
     * PC 网页支付自动提交表单 HTML
     */
    private String formHtml;

    /**
     * App 调起支付串
     */
    private String orderString;

    /**
     * 预支付会话标识
     */
    private String prepayId;

    /**
     * JSAPI/小程序调起参数 JSON
     */
    private String jsapiParamsJson;

    /**
     * App 调起结构化参数 JSON
     */
    private String appParamsJson;
}
