package io.github.atengk.solid.ext.job.service;

import io.github.atengk.boot.core.exception.BusinessException;
import io.github.atengk.solid.ext.job.enums.ExtJobResultCode;
import io.github.atengk.solid.ext.job.properties.SolidExtJobProperties;
import io.github.atengk.solid.ext.job.support.ExtJobAccessResolver;
import lombok.extern.slf4j.Slf4j;
import org.springframework.util.StringUtils;

import java.io.Closeable;
import java.io.IOException;
import java.io.InputStream;
import java.net.URI;
import java.net.URLDecoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.net.http.HttpTimeoutException;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/**
 * 受权控制台同源 BFF 反向代理核心服务（纯 JDK 21 {@link HttpClient}，零 {@code jakarta.servlet} 依赖）。
 * <p>
 * 架构职责与安全边界：
 * 1. 静态资源通道（{@link #proxyStatic}）：仅放行 {@code GET}/{@code HEAD} 及严格白名单路径
 *    （{@code ""}、{@code "/"}、{@code "/index.html"}、{@code "/favicon.svg"}、{@code "/embed-sdk.js"}、{@code "/assets/**"}），
 *    转发时绝不注入任何可信身份头或代理共享密钥，并按需改写上游相对重定向路径；
 * 2. 控制面 API / SSE 通道（{@link #proxyApi}）：先经 {@link ExtJobAccessResolver} 完成实时租户、套餐与权限裁决，
 *    剥离全部客户端伪造代理头、令牌头及查询串中的 {@code tenantId} 参数，注入宿主权威 {@code X-Forwarded-*} 与代理共享密钥后转发；
 * 3. SSE 实时日志流（{@code /api/v1/executions/{id}/logs/stream} 或上游 {@code text/event-stream}）：
 *    采用 {@code HTTP/1.1} 零缓冲流式直通，附加 {@code X-Accel-Buffering: no} 与 {@code Cache-Control: no-cache, no-store, no-transform}。
 * </p>
 *
 * @author Ateng
 * @since 2027-01-01
 */
@Slf4j
public class ExtJobConsoleProxyService {

    /**
     * 最大允许代理请求体字节数（2 MiB，与网关默认内存上限对齐，防止超大载荷 OOM）
     */
    public static final int MAX_REQUEST_BODY_BYTES = 2 * 1024 * 1024;

    private static final String HEADER_X_FORWARDED_PREFIX = "X-Forwarded-Prefix";
    private static final String HEADER_X_FORWARDED_USER = "X-Forwarded-User";
    private static final String HEADER_X_FORWARDED_USER_NAME = "X-Forwarded-User-Name";
    private static final String HEADER_X_FORWARDED_PERMISSIONS = "X-Forwarded-Permissions";
    private static final String HEADER_X_FORWARDED_WORKER_GROUPS = "X-Forwarded-Worker-Groups";
    private static final String HEADER_X_FORWARDED_TENANT = "X-Forwarded-Tenant";
    private static final String HEADER_X_FORWARDED_AVAILABLE_TENANTS = "X-Forwarded-Available-Tenants";

    /**
     * 允许转发到上游的非敏感静态资源请求头白名单（小写）
     */
    private static final Set<String> ALLOWED_STATIC_REQUEST_HEADERS = Set.of(
            "accept",
            "accept-language",
            "if-none-match",
            "if-modified-since",
            "cache-control"
    );

    /**
     * 允许转发到上游的控制面 API 请求头白名单（小写，默认白名单模式彻底杜绝未知敏感头或伪造头穿透）
     */
    private static final Set<String> ALLOWED_API_REQUEST_HEADERS = Set.of(
            "accept",
            "accept-language",
            "content-type",
            "cache-control",
            "if-none-match",
            "if-modified-since",
            "last-event-id",
            "x-trace-id",
            "traceparent",
            "tracestate"
    );

    /**
     * 允许回传给浏览器的上游安全响应头白名单（小写，自动剔除 hop-by-hop 与 Set-Cookie）
     */
    private static final Set<String> ALLOWED_RESPONSE_HEADERS = Set.of(
            "content-type",
            "cache-control",
            "etag",
            "last-modified",
            "content-disposition",
            "location",
            "content-security-policy",
            "x-content-type-options",
            "x-accel-buffering",
            "vary"
    );

    private final SolidExtJobProperties properties;
    private final ExtJobAccessResolver accessResolver;
    private final HttpClient httpClient;

    public ExtJobConsoleProxyService(SolidExtJobProperties properties,
                                     ExtJobAccessResolver accessResolver) {
        this(properties, accessResolver, buildHttpClient(properties));
    }

    ExtJobConsoleProxyService(SolidExtJobProperties properties,
                              ExtJobAccessResolver accessResolver,
                              HttpClient httpClient) {
        this.properties = properties;
        this.accessResolver = accessResolver;
        this.httpClient = httpClient;
    }

    private static HttpClient buildHttpClient(SolidExtJobProperties properties) {
        Duration connectTimeout = properties != null && properties.getConsole() != null
                && properties.getConsole().getConnectTimeout() != null
                ? properties.getConsole().getConnectTimeout()
                : Duration.ofSeconds(5);
        // 固定 HTTP/1.1 并禁止自动跟随重定向：避免 cleartext h2c 升级干扰 POST / SSE，且让 302 交由宿主重写相对前缀
        return HttpClient.newBuilder()
                .version(HttpClient.Version.HTTP_1_1)
                .connectTimeout(connectTimeout)
                .followRedirects(HttpClient.Redirect.NEVER)
                .build();
    }

    /**
     * 代理转发控制台静态页面与构建产物（零身份头、零密钥、仅允许 GET/HEAD）。
     *
     * @param request 已由控制层剥离路径前缀的代理请求快照
     * @return 上游流式响应句柄（调用方必须在消费后关闭）
     */
    public ProxyStreamResponse proxyStatic(ProxyHttpRequest request) {
        String method = normalizeMethod(request.method());
        if (!"GET".equals(method) && !"HEAD".equals(method)) {
            throw new BusinessException(ExtJobResultCode.METHOD_NOT_ALLOWED);
        }
        String subPath = validateAndNormalizeSubPath(request.subPath(), request.rawRequestUri());
        if (!isAllowedStaticSubPath(subPath)) {
            throw new BusinessException(ExtJobResultCode.INVALID_PROXY_PATH);
        }

        URI targetUri = buildUpstreamUri(subPath, sanitizeStaticQuery(request.rawQuery()));
        HttpRequest.Builder builder = HttpRequest.newBuilder(targetUri)
                .timeout(resolveRequestTimeout())
                .header(HEADER_X_FORWARDED_PREFIX, SolidExtJobProperties.CONSOLE_PROXY_PREFIX);

        copyAllowedHeaders(request.headers(), ALLOWED_STATIC_REQUEST_HEADERS, builder);

        HttpRequest upstreamReq = "HEAD".equals(method)
                ? builder.method("HEAD", HttpRequest.BodyPublishers.noBody()).build()
                : builder.GET().build();

        return executeUpstreamRequest(upstreamReq, false);
    }

    /**
     * 代理转发受权控制面 REST API 与实时 SSE 日志流。
     *
     * @param request 已由控制层剥离路径前缀的代理请求快照
     * @return 上游流式响应句柄（调用方必须在消费后关闭）
     */
    public ProxyStreamResponse proxyApi(ProxyHttpRequest request) {
        String method = normalizeMethod(request.method());
        String subPath = validateAndNormalizeSubPath(request.subPath(), request.rawRequestUri());
        if (!isAllowedApiSubPath(subPath)) {
            throw new BusinessException(ExtJobResultCode.INVALID_PROXY_PATH);
        }

        // 1. 提取客户端声明的独立调度租户头与可选查询参数 tenantId，交由裁决器完成权限与防伪造核验
        String tenantHeaderName = properties.getConsole().resolveTenantHeaderName();
        String requestedTenantHeader = findFirstHeaderIgnoreCase(request.headers(), tenantHeaderName);
        QueryExtractResult queryExtract = extractAndStripTenantQueryParam(request.rawQuery());
        ExtJobAccessResolver.ExtJobProxyIdentity identity =
                accessResolver.resolveProxyIdentity(requestedTenantHeader, queryExtract.tenantId());

        // 2. 构造上游请求：严格走安全头白名单，彻底隔绝客户端伪造头、Cookie、Authorization 与 satoken-admin
        boolean ssePath = isExecutionLogStreamSubPath(subPath);
        Duration timeout = ssePath ? resolveSseReadTimeout() : resolveRequestTimeout();
        URI targetUri = buildUpstreamUri(subPath, queryExtract.sanitizedQuery());
        HttpRequest.Builder builder = HttpRequest.newBuilder(targetUri)
                .timeout(timeout)
                .header(HEADER_X_FORWARDED_PREFIX, SolidExtJobProperties.CONSOLE_PROXY_PREFIX)
                .header(HEADER_X_FORWARDED_USER, identity.userId())
                .header(HEADER_X_FORWARDED_USER_NAME, identity.userName())
                .header(HEADER_X_FORWARDED_PERMISSIONS, String.join(",", identity.upstreamPermissions()))
                .header(HEADER_X_FORWARDED_TENANT, identity.effectiveTenantScope());

        if (!identity.allowedWorkerGroups().isEmpty()) {
            builder.header(HEADER_X_FORWARDED_WORKER_GROUPS, String.join(",", identity.allowedWorkerGroups()));
        }
        if (!identity.availableTenants().isEmpty()) {
            builder.header(HEADER_X_FORWARDED_AVAILABLE_TENANTS, String.join(",", identity.availableTenants()));
        }
        String sharedSecret = properties.getConsole().getProxySharedSecret();
        if (StringUtils.hasText(sharedSecret)) {
            builder.header(properties.getConsole().resolveProxySharedSecretHeader(), sharedSecret.trim());
        }

        copyAllowedHeaders(request.headers(), ALLOWED_API_REQUEST_HEADERS, builder);

        byte[] bodyBytes = request.body();
        if (bodyBytes != null && bodyBytes.length > MAX_REQUEST_BODY_BYTES) {
            throw new BusinessException(ExtJobResultCode.INVALID_PROXY_PATH, "调度控制面请求体超过 2MB 上限");
        }
        HttpRequest.BodyPublisher bodyPublisher = (bodyBytes != null && bodyBytes.length > 0)
                ? HttpRequest.BodyPublishers.ofByteArray(bodyBytes)
                : HttpRequest.BodyPublishers.noBody();
        HttpRequest upstreamReq = builder.method(method, bodyPublisher).build();

        return executeUpstreamRequest(upstreamReq, ssePath);
    }

    private ProxyStreamResponse executeUpstreamRequest(HttpRequest upstreamReq, boolean expectedSse) {
        try {
            HttpResponse<InputStream> response = httpClient.send(
                    upstreamReq, HttpResponse.BodyHandlers.ofInputStream()
            );
            int statusCode = response.statusCode();
            Map<String, List<String>> filteredHeaders = filterAndRewriteResponseHeaders(
                    response.headers().map(), statusCode, expectedSse
            );
            boolean isSse = expectedSse || isEventStreamContentType(filteredHeaders);
            if (isSse && statusCode >= 200 && statusCode < 300) {
                filteredHeaders.put("X-Accel-Buffering", List.of("no"));
                filteredHeaders.put("Cache-Control", List.of("no-cache, no-store, no-transform"));
            }
            return new ProxyStreamResponse(statusCode, filteredHeaders, isSse, response.body());
        } catch (HttpTimeoutException ex) {
            log.warn("受权控制台代理访问上游超时: uri={}", safeUriForLog(upstreamReq.uri()), ex);
            throw new BusinessException(ExtJobResultCode.UPSTREAM_TIMEOUT, "访问外置任务调度中心超时", ex);
        } catch (InterruptedException ex) {
            Thread.currentThread().interrupt();
            throw new BusinessException(ExtJobResultCode.UPSTREAM_UNAVAILABLE, "访问外置任务调度中心被中断", ex);
        } catch (IOException ex) {
            log.warn("受权控制台代理连接上游失败: uri={}", safeUriForLog(upstreamReq.uri()), ex);
            throw new BusinessException(ExtJobResultCode.UPSTREAM_UNAVAILABLE, "外置任务调度中心暂不可用", ex);
        }
    }

    private URI buildUpstreamUri(String subPath, String sanitizedQuery) {
        String upstreamOrigin = properties != null ? properties.resolveConsoleUpstreamUrl() : null;
        if (!StringUtils.hasText(upstreamOrigin)) {
            throw new BusinessException(ExtJobResultCode.UPSTREAM_NOT_CONFIGURED);
        }
        String upstreamBasePath = properties.getConsole().resolveNormalizedUpstreamBasePath();
        String fullPath = "/".equals(upstreamBasePath)
                ? (subPath.isEmpty() ? "/" : subPath)
                : upstreamBasePath + subPath;
        StringBuilder url = new StringBuilder(upstreamOrigin.length() + fullPath.length() + 32);
        url.append(upstreamOrigin).append(fullPath);
        if (StringUtils.hasText(sanitizedQuery)) {
            url.append('?').append(sanitizedQuery);
        }
        try {
            return URI.create(url.toString());
        } catch (IllegalArgumentException ex) {
            throw new BusinessException(ExtJobResultCode.PROXY_CONFIG_INVALID, "上游调度中心请求地址构造失败", ex);
        }
    }

    private Map<String, List<String>> filterAndRewriteResponseHeaders(Map<String, List<String>> upstreamHeaders,
                                                                      int statusCode,
                                                                      boolean expectedSse) {
        Map<String, List<String>> out = new LinkedHashMap<>();
        if (upstreamHeaders == null) {
            return out;
        }
        String upstreamBasePath = properties.getConsole().resolveNormalizedUpstreamBasePath();
        String expectedPublicBase = SolidExtJobProperties.CONSOLE_PROXY_PREFIX + upstreamBasePath;
        for (Map.Entry<String, List<String>> entry : upstreamHeaders.entrySet()) {
            String name = entry.getKey();
            if (name == null || !ALLOWED_RESPONSE_HEADERS.contains(name.toLowerCase(Locale.ROOT))) {
                continue;
            }
            List<String> values = entry.getValue();
            if (values == null || values.isEmpty()) {
                continue;
            }
            if ("location".equalsIgnoreCase(name) && statusCode >= 300 && statusCode < 400) {
                String rewritten = rewriteRedirectLocation(values.getFirst(), upstreamBasePath, expectedPublicBase);
                if (rewritten != null) {
                    out.put("Location", List.of(rewritten));
                }
                continue;
            }
            if (expectedSse && "content-length".equalsIgnoreCase(name)) {
                continue;
            }
            out.put(name, List.copyOf(values));
        }
        return out;
    }

    /**
     * 安全改写上游重定向 {@code Location}，仅允许落在同源控制台代理前缀内的相对路径，杜绝开放重定向。
     */
    static String rewriteRedirectLocation(String rawLocation,
                                          String upstreamBasePath,
                                          String expectedPublicBase) {
        if (!StringUtils.hasText(rawLocation)) {
            return null;
        }
        String trimmed = rawLocation.trim();
        if (containsControlChar(trimmed) || trimmed.startsWith("//") || trimmed.contains("\\")) {
            return null;
        }
        if (trimmed.startsWith(expectedPublicBase + "/") || trimmed.equals(expectedPublicBase)) {
            return trimmed;
        }
        if (trimmed.startsWith(upstreamBasePath + "/") || trimmed.equals(upstreamBasePath)) {
            return SolidExtJobProperties.CONSOLE_PROXY_PREFIX + trimmed;
        }
        return null;
    }

    /**
     * 严格校验路径边界，阻断 {@code ..}、反斜杠、编码穿越（{@code %2e}/{@code %2f}/{@code %5c}）、控制字符与双斜杠。
     */
    public static String validateAndNormalizeSubPath(String subPath, String rawRequestUri) {
        String candidate = subPath == null ? "" : subPath;
        checkRawSegmentSafety(candidate);
        if (StringUtils.hasText(rawRequestUri)) {
            checkRawSegmentSafety(rawRequestUri);
        }
        if (!candidate.isEmpty() && !candidate.startsWith("/")) {
            throw new BusinessException(ExtJobResultCode.INVALID_PROXY_PATH);
        }
        return candidate;
    }

    private static void checkRawSegmentSafety(String text) {
        if (containsControlChar(text)
                || text.contains("\\")
                || text.contains("..")
                || text.contains("//")) {
            throw new BusinessException(ExtJobResultCode.INVALID_PROXY_PATH);
        }
        String lower = text.toLowerCase(Locale.ROOT);
        if (lower.contains("%2e") || lower.contains("%2f") || lower.contains("%5c") || lower.contains("%00")) {
            throw new BusinessException(ExtJobResultCode.INVALID_PROXY_PATH);
        }
    }

    /**
     * 判断规范化子路径是否属于控制台静态资源白名单（严禁命中 {@code /api/**}）。
     */
    public static boolean isAllowedStaticSubPath(String subPath) {
        if (subPath == null) {
            return false;
        }
        if (subPath.equals("")
                || subPath.equals("/")
                || subPath.equals("/index.html")
                || subPath.equals("/favicon.svg")
                || subPath.equals("/embed-sdk.js")) {
            return true;
        }
        return subPath.startsWith("/assets/") && subPath.length() > "/assets/".length();
    }

    /**
     * 判断规范化子路径是否属于控制面 API 白名单（{@code /api/v1/**}）。
     */
    public static boolean isAllowedApiSubPath(String subPath) {
        return subPath != null && (subPath.equals("/api/v1") || subPath.startsWith("/api/v1/"));
    }

    /**
     * 判断子路径是否为执行日志实时 SSE 订阅端点（{@code /api/v1/executions/{id}/logs/stream}）。
     */
    public static boolean isExecutionLogStreamSubPath(String subPath) {
        if (subPath == null) {
            return false;
        }
        String prefix = "/api/v1/executions/";
        String suffix = "/logs/stream";
        if (!subPath.startsWith(prefix) || !subPath.endsWith(suffix)) {
            return false;
        }
        String idSegment = subPath.substring(prefix.length(), subPath.length() - suffix.length());
        return !idSegment.isEmpty() && idSegment.indexOf('/') < 0;
    }

    /**
     * 从原始查询串中提取可选 {@code tenantId} 参数并构造已剥离 {@code tenantId} 的安全转发查询串。
     */
    static QueryExtractResult extractAndStripTenantQueryParam(String rawQuery) {
        if (!StringUtils.hasText(rawQuery)) {
            return new QueryExtractResult(null, "");
        }
        if (containsControlChar(rawQuery)) {
            throw new BusinessException(ExtJobResultCode.INVALID_PROXY_PATH, "查询参数包含非法控制字符");
        }
        String extractedTenantId = null;
        List<String> kept = new ArrayList<>();
        for (String pair : rawQuery.split("&")) {
            if (pair.isEmpty()) {
                continue;
            }
            int eq = pair.indexOf('=');
            String rawKey = eq >= 0 ? pair.substring(0, eq) : pair;
            String decodedKey = decodeQueryComponent(rawKey);
            if ("tenantId".equals(decodedKey)) {
                String rawVal = eq >= 0 ? pair.substring(eq + 1) : "";
                String decodedVal = decodeQueryComponent(rawVal).trim();
                if (!decodedVal.isEmpty()) {
                    if (extractedTenantId != null && !extractedTenantId.equals(decodedVal)) {
                        throw new BusinessException(ExtJobResultCode.TENANT_SCOPE_FORBIDDEN, "查询参数重复声明了冲突的 tenantId");
                    }
                    extractedTenantId = decodedVal;
                }
                continue;
            }
            kept.add(pair);
        }
        return new QueryExtractResult(extractedTenantId, String.join("&", kept));
    }

    private static String sanitizeStaticQuery(String rawQuery) {
        if (!StringUtils.hasText(rawQuery)) {
            return "";
        }
        if (containsControlChar(rawQuery)) {
            throw new BusinessException(ExtJobResultCode.INVALID_PROXY_PATH);
        }
        return rawQuery;
    }

    private static String decodeQueryComponent(String raw) {
        try {
            return URLDecoder.decode(raw, StandardCharsets.UTF_8);
        } catch (IllegalArgumentException ex) {
            throw new BusinessException(ExtJobResultCode.INVALID_PROXY_PATH, "查询参数百分号编码非法", ex);
        }
    }

    private static void copyAllowedHeaders(Map<String, List<String>> inboundHeaders,
                                           Set<String> allowlist,
                                           HttpRequest.Builder builder) {
        if (inboundHeaders == null || inboundHeaders.isEmpty()) {
            return;
        }
        for (Map.Entry<String, List<String>> entry : inboundHeaders.entrySet()) {
            String name = entry.getKey();
            if (!StringUtils.hasText(name) || !allowlist.contains(name.toLowerCase(Locale.ROOT))) {
                continue;
            }
            List<String> values = entry.getValue();
            if (values == null) {
                continue;
            }
            for (String value : values) {
                if (value != null && !containsControlChar(value)) {
                    builder.header(name, value);
                }
            }
        }
    }

    private static String findFirstHeaderIgnoreCase(Map<String, List<String>> headers, String targetName) {
        if (headers == null || !StringUtils.hasText(targetName)) {
            return null;
        }
        for (Map.Entry<String, List<String>> entry : headers.entrySet()) {
            if (entry.getKey() != null && entry.getKey().equalsIgnoreCase(targetName)) {
                List<String> values = entry.getValue();
                if (values != null && !values.isEmpty()) {
                    return values.getFirst();
                }
            }
        }
        return null;
    }

    private static boolean isEventStreamContentType(Map<String, List<String>> headers) {
        for (Map.Entry<String, List<String>> entry : headers.entrySet()) {
            if ("content-type".equalsIgnoreCase(entry.getKey()) && entry.getValue() != null) {
                for (String val : entry.getValue()) {
                    if (val != null && val.toLowerCase(Locale.ROOT).contains("text/event-stream")) {
                        return true;
                    }
                }
            }
        }
        return false;
    }

    private Duration resolveRequestTimeout() {
        Duration configured = properties != null && properties.getConsole() != null
                ? properties.getConsole().getRequestTimeout()
                : null;
        return configured != null && !configured.isNegative() && !configured.isZero()
                ? configured
                : Duration.ofSeconds(30);
    }

    private Duration resolveSseReadTimeout() {
        Duration configured = properties != null && properties.getConsole() != null
                ? properties.getConsole().getSseReadTimeout()
                : null;
        return configured != null && !configured.isNegative() && !configured.isZero()
                ? configured
                : Duration.ofMinutes(30);
    }

    private static String normalizeMethod(String method) {
        return StringUtils.hasText(method) ? method.trim().toUpperCase(Locale.ROOT) : "GET";
    }

    private static boolean containsControlChar(String text) {
        for (int i = 0; i < text.length(); i++) {
            char ch = text.charAt(i);
            if (ch < 0x20 || ch == 0x7F) {
                return true;
            }
        }
        return false;
    }

    private static String safeUriForLog(URI uri) {
        if (uri == null) {
            return "";
        }
        return uri.getScheme() + "://" + uri.getAuthority() + uri.getPath();
    }

    record QueryExtractResult(String tenantId, String sanitizedQuery) {
    }

    /**
     * 控制层提取并传入代理服务的纯 Java HTTP 请求快照（零 Servlet 耦合）。
     */
    public record ProxyHttpRequest(
            String method,
            String subPath,
            String rawRequestUri,
            String rawQuery,
            Map<String, List<String>> headers,
            byte[] body
    ) {
    }

    /**
     * 上游流式代理响应句柄（调用方必须在写回响应体后确保关闭 {@code bodyStream}）。
     */
    public record ProxyStreamResponse(
            int statusCode,
            Map<String, List<String>> headers,
            boolean sse,
            InputStream bodyStream
    ) implements Closeable {

        @Override
        public void close() throws IOException {
            if (bodyStream != null) {
                bodyStream.close();
            }
        }
    }
}
