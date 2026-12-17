package io.github.atengk.solid.common.spi.pay;

import java.io.Serial;
import java.io.Serializable;
import java.math.BigDecimal;
import java.time.LocalDateTime;

/**
 * 统一下单结果（含跨场景扁平支付凭据与标准字段）。
 *
 * @param available       支付扩展是否可用（停用或裁剪态为 {@code false}）
 * @param payOrderNo      平台全局唯一支付单号
 * @param channel         支付渠道类型
 * @param tradeScene      交易场景类型
 * @param merchantCode    实际命中的逻辑商户编码
 * @param status          当前订单主状态
 * @param amount          应付金额（元）
 * @param qrCode          扫码支付二维码内容
 * @param payUrl          网页或 H5 跳转支付地址
 * @param formHtml        支付宝网页支付自动提交表单 HTML
 * @param orderString     App 支付签名订单串
 * @param prepayId        渠道预支付会话标识
 * @param jsapiParamsJson 小程序/公众号 JSAPI 调起参数 JSON
 * @param appParamsJson   App 端调起参数 JSON
 * @param expireTime      订单过期时间
 * @author Ateng
 * @since 2026-12-17
 */
public record PayUnifiedOrderResult(
        boolean available,
        String payOrderNo,
        PayChannelType channel,
        PayTradeScene tradeScene,
        String merchantCode,
        PayOrderState status,
        BigDecimal amount,
        String qrCode,
        String payUrl,
        String formHtml,
        String orderString,
        String prepayId,
        String jsapiParamsJson,
        String appParamsJson,
        LocalDateTime expireTime
) implements Serializable {

    @Serial
    private static final long serialVersionUID = 1L;

    /**
     * 构造扩展不可用时的占位返回结果。
     *
     * @return {@code available = false} 的空结果
     */
    public static PayUnifiedOrderResult unavailable() {
        return new PayUnifiedOrderResult(false, null, null, null, null,
                null, null, null, null, null, null, null, null, null, null);
    }
}
