package io.github.atengk.solid.ext.pay.controller;

import io.github.atengk.boot.satoken.annotation.Anonymous;
import io.github.atengk.solid.ext.pay.model.PayNotifyInboundRequest;
import io.github.atengk.solid.ext.pay.properties.SolidExtPayProperties;
import io.github.atengk.solid.ext.pay.service.PayNotifyService;
import jakarta.servlet.http.HttpServletRequest;
import lombok.RequiredArgsConstructor;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.http.ResponseEntity;
import org.springframework.util.StringUtils;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.net.URLDecoder;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.util.Collections;
import java.util.Enumeration;
import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;

/**
 * 防伪单入口异步支付回调控制器（路由前缀：{@code /public/ext/pay/notify}）。
 * <p>
 * 强制标注 {@link Anonymous}，仅采集白名单请求头并按上限有界读取原始字节流，
 * 返回渠道原生 {@link ResponseEntity}（严禁包装 {@code Result<T>}）。
 * </p>
 *
 * @author Ateng
 * @since 2026-12-17
 */
@RestController
@RequestMapping("/public/ext/pay/notify")
@Anonymous
@RequiredArgsConstructor
@ConditionalOnProperty(prefix = "ateng.solid.ext.pay", name = "enabled", havingValue = "true")
public class PayPublicNotifyController {

    private final PayNotifyService payNotifyService;
    private final SolidExtPayProperties properties;

    /**
     * 接收微信、支付宝或 {@code MOCK} 通道异步回调通知。
     *
     * @param channel     渠道路径段（{@code wechat} / {@code alipay} / {@code mock}）
     * @param notifyToken 24 位防伪回调令牌
     * @param request     原始 HTTP 请求
     * @return 渠道原生应答实体（不经过 {@code Result<T>} 包装）
     */
    @Anonymous
    @PostMapping("/{channel}/{notifyToken}")
    public ResponseEntity<String> receiveNotify(
            @PathVariable String channel,
            @PathVariable String notifyToken,
            HttpServletRequest request
    ) {
        int maxBytes = Math.max(1024, properties.getMaxNotifyBodyBytes());
        byte[] rawBytes = readBoundedBytes(request, maxBytes);
        String rawBody = new String(rawBytes, StandardCharsets.UTF_8);
        String contentType = request.getContentType();
        Map<String, String> whitelistHeaders = extractWhitelistHeaders(request);
        Map<String, String> formParams = extractFormParams(request, contentType, rawBody, channel);
        // Servlet 容器/过滤器在处理 application/x-www-form-urlencoded 时会预先消费 InputStream 填充 ParameterMap；
        // 若原始字节流已空而表单参数非空，还原规范表单体供日志审计快照与后续重放使用。
        String effectiveRawBody = StringUtils.hasText(rawBody) || formParams.isEmpty()
                ? rawBody
                : reconstructFormBody(formParams);
        int effectiveBodySize = rawBytes.length > 0
                ? rawBytes.length
                : effectiveRawBody.getBytes(StandardCharsets.UTF_8).length;

        PayNotifyInboundRequest inbound = new PayNotifyInboundRequest(
                channel,
                notifyToken,
                effectiveRawBody,
                effectiveBodySize,
                contentType,
                whitelistHeaders,
                formParams,
                resolveClientIp(request)
        );
        return payNotifyService.handleInboundNotify(inbound);
    }

    private static byte[] readBoundedBytes(HttpServletRequest request, int maxBytes) {
        int readLimit = maxBytes + 1;
        try (InputStream in = request.getInputStream();
             ByteArrayOutputStream out = new ByteArrayOutputStream(Math.min(4096, readLimit))) {
            byte[] buffer = new byte[4096];
            int total = 0;
            int read;
            while ((read = in.read(buffer, 0, Math.min(buffer.length, readLimit - total))) != -1) {
                out.write(buffer, 0, read);
                total += read;
                if (total >= readLimit) {
                    break;
                }
            }
            return out.toByteArray();
        } catch (IOException ex) {
            return new byte[0];
        }
    }

    private static Map<String, String> extractWhitelistHeaders(HttpServletRequest request) {
        Map<String, String> result = new LinkedHashMap<>();
        Enumeration<String> names = request.getHeaderNames();
        if (names == null) {
            return result;
        }
        while (names.hasMoreElements()) {
            String name = names.nextElement();
            if (isWhitelistedHeader(name)) {
                String value = request.getHeader(name);
                if (value != null) {
                    result.put(name, value);
                }
            }
        }
        return result;
    }

    private static boolean isWhitelistedHeader(String headerName) {
        if (!StringUtils.hasText(headerName)) {
            return false;
        }
        String lower = headerName.toLowerCase(Locale.ROOT);
        return lower.startsWith("wechatpay-")
                || lower.startsWith("x-mock-pay-")
                || "content-type".equals(lower);
    }

    private static Map<String, String> extractFormParams(
            HttpServletRequest request,
            String contentType,
            String rawBody,
            String channel
    ) {
        boolean alipayLike = channel != null && "alipay".equalsIgnoreCase(channel.trim());
        boolean formEncoded = contentType != null
                && contentType.toLowerCase(Locale.ROOT).contains("application/x-www-form-urlencoded");
        if (!alipayLike && !formEncoded) {
            return Collections.emptyMap();
        }
        if (StringUtils.hasText(rawBody)) {
            Map<String, String> parsed = new LinkedHashMap<>();
            for (String pair : rawBody.split("&")) {
                if (pair.isEmpty()) {
                    continue;
                }
                int idx = pair.indexOf('=');
                String key = idx >= 0 ? pair.substring(0, idx) : pair;
                String val = idx >= 0 ? pair.substring(idx + 1) : "";
                parsed.put(
                        URLDecoder.decode(key, StandardCharsets.UTF_8),
                        URLDecoder.decode(val, StandardCharsets.UTF_8)
                );
            }
            if (!parsed.isEmpty()) {
                return parsed;
            }
        }
        Map<String, String[]> paramMap = request.getParameterMap();
        if (paramMap == null || paramMap.isEmpty()) {
            return Collections.emptyMap();
        }
        Map<String, String> fallback = new LinkedHashMap<>();
        paramMap.forEach((key, values) -> {
            if (key != null && values != null && values.length > 0) {
                fallback.put(key, String.join(",", values));
            }
        });
        return fallback;
    }

    private static String reconstructFormBody(Map<String, String> formParams) {
        StringBuilder sb = new StringBuilder();
        for (Map.Entry<String, String> entry : formParams.entrySet()) {
            if (sb.length() > 0) {
                sb.append('&');
            }
            sb.append(URLEncoder.encode(entry.getKey(), StandardCharsets.UTF_8));
            sb.append('=');
            sb.append(URLEncoder.encode(entry.getValue(), StandardCharsets.UTF_8));
        }
        return sb.toString();
    }

    private static String resolveClientIp(HttpServletRequest request) {
        String forwarded = request.getHeader("X-Forwarded-For");
        if (StringUtils.hasText(forwarded)) {
            int comma = forwarded.indexOf(',');
            return (comma >= 0 ? forwarded.substring(0, comma) : forwarded).trim();
        }
        String realIp = request.getHeader("X-Real-IP");
        if (StringUtils.hasText(realIp)) {
            return realIp.trim();
        }
        return request.getRemoteAddr();
    }
}
