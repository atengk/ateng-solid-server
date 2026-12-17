package io.github.atengk.solid.ext.pay.model;

import java.util.Collections;
import java.util.Map;

/**
 * 与 Servlet 容器解耦的公开异步回调入站请求传递对象。
 *
 * @param channelSegment   URL 路径渠道段（{@code wechat} / {@code alipay} / {@code mock}）
 * @param notifyToken      URL 路径防伪回调令牌
 * @param rawBody          按 UTF-8 解码的原始请求体字符串
 * @param bodySizeBytes    原始请求体真实字节长度（用于 256KB 硬限检测）
 * @param contentType      入站 {@code Content-Type} 标头
 * @param whitelistHeaders 已过滤的白名单请求头（仅含 {@code Wechatpay-*}、{@code X-Mock-Pay-*}、{@code Content-Type}）
 * @param formParams       表单参数字典（供支付宝表单回调验签使用）
 * @param clientIp         来源客户端 IP
 *
 * @author Ateng
 * @since 2026-12-17
 */
public record PayNotifyInboundRequest(
        String channelSegment,
        String notifyToken,
        String rawBody,
        int bodySizeBytes,
        String contentType,
        Map<String, String> whitelistHeaders,
        Map<String, String> formParams,
        String clientIp
) {

    public PayNotifyInboundRequest {
        whitelistHeaders = whitelistHeaders != null ? Collections.unmodifiableMap(whitelistHeaders) : Collections.emptyMap();
        formParams = formParams != null ? Collections.unmodifiableMap(formParams) : Collections.emptyMap();
    }
}
