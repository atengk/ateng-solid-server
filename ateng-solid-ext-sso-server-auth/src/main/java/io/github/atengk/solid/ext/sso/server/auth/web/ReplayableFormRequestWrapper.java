package io.github.atengk.solid.ext.sso.server.auth.web;

import jakarta.servlet.ReadListener;
import jakarta.servlet.ServletInputStream;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletRequestWrapper;
import org.springframework.http.MediaType;
import org.springframework.util.StringUtils;

import java.io.BufferedReader;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;

/**
 * 有界可重放 {@code application/x-www-form-urlencoded} 请求包装器（上限 64KB），
 * 供前置过滤器只读探测表单参数而不破坏下游 {@code OAuth2TokenEndpoint} / {@code OAuth2LogoutEndpoint} 读体。
 *
 * @author Ateng
 * @since 2026-12-15
 */
final class ReplayableFormRequestWrapper extends HttpServletRequestWrapper {

    private static final int MAX_BODY_BYTES = 65_536;

    private final byte[] cachedBody;
    private final Map<String, String> parsedFormParams;

    private ReplayableFormRequestWrapper(HttpServletRequest request, byte[] cachedBody, Map<String, String> parsedFormParams) {
        super(request);
        this.cachedBody = cachedBody;
        this.parsedFormParams = parsedFormParams;
    }

    /**
     * 按需包装表单 POST 请求；非表单请求或已解析参数容器直接返回 {@code null}。
     *
     * @param request 原始 HTTP 请求
     * @return 可重放包装器或 {@code null}
     * @throws IOException 读取请求体失败
     */
    static ReplayableFormRequestWrapper wrapIfNeeded(HttpServletRequest request) throws IOException {
        if (!"POST".equalsIgnoreCase(request.getMethod())) {
            return null;
        }
        String contentType = request.getContentType();
        if (contentType == null
                || !contentType.toLowerCase(Locale.ROOT).contains(MediaType.APPLICATION_FORM_URLENCODED_VALUE)) {
            return null;
        }
        if (request.getParameterMap() != null && !request.getParameterMap().isEmpty()) {
            return null;
        }
        byte[] body = readBoundedBytes(request.getInputStream());
        if (body == null) {
            return null;
        }
        Map<String, String> params = parseFormBody(new String(body, StandardCharsets.UTF_8));
        return new ReplayableFormRequestWrapper(request, body, params);
    }

    /**
     * 读取缓存或原生参数映射中的首个表单值。
     *
     * @param name 参数名
     * @return 首个值或 {@code null}
     */
    String getFormParam(String name) {
        String value = parsedFormParams.get(name);
        return StringUtils.hasText(value) ? value.trim() : null;
    }

    @Override
    public ServletInputStream getInputStream() {
        ByteArrayInputStream bais = new ByteArrayInputStream(cachedBody);
        return new ServletInputStream() {
            @Override
            public boolean isFinished() {
                return bais.available() == 0;
            }

            @Override
            public boolean isReady() {
                return true;
            }

            @Override
            public void setReadListener(ReadListener readListener) {
                // 同步缓存体不支持异步读监听
            }

            @Override
            public int read() {
                return bais.read();
            }
        };
    }

    @Override
    public BufferedReader getReader() {
        return new BufferedReader(new InputStreamReader(getInputStream(), StandardCharsets.UTF_8));
    }

    private static byte[] readBoundedBytes(InputStream in) throws IOException {
        ByteArrayOutputStream out = new ByteArrayOutputStream(256);
        byte[] buffer = new byte[1024];
        int total = 0;
        int read;
        while ((read = in.read(buffer)) != -1) {
            total += read;
            if (total > MAX_BODY_BYTES) {
                return null;
            }
            out.write(buffer, 0, read);
        }
        return out.toByteArray();
    }

    private static Map<String, String> parseFormBody(String rawBody) {
        if (!StringUtils.hasText(rawBody)) {
            return Collections.emptyMap();
        }
        Map<String, String> map = new LinkedHashMap<>();
        for (String pair : rawBody.split("&")) {
            if (pair.isEmpty()) {
                continue;
            }
            int eq = pair.indexOf('=');
            try {
                String key = eq >= 0
                        ? URLDecoder.decode(pair.substring(0, eq), StandardCharsets.UTF_8)
                        : URLDecoder.decode(pair, StandardCharsets.UTF_8);
                String val = eq >= 0
                        ? URLDecoder.decode(pair.substring(eq + 1), StandardCharsets.UTF_8)
                        : "";
                map.putIfAbsent(key, val);
            } catch (IllegalArgumentException ignored) {
                // 非法编码交由下游协议端点统一输出 RFC 400
            }
        }
        return map;
    }
}
