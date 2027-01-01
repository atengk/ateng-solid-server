package io.github.atengk.solid.ext.job.controller;

import cn.dev33.satoken.annotation.SaCheckLogin;
import io.github.atengk.boot.core.exception.BusinessException;
import io.github.atengk.boot.satoken.annotation.Anonymous;
import io.github.atengk.solid.common.constant.SolidConstants;
import io.github.atengk.solid.ext.job.enums.ExtJobResultCode;
import io.github.atengk.solid.ext.job.properties.SolidExtJobProperties;
import io.github.atengk.solid.ext.job.service.ExtJobConsoleProxyService;
import jakarta.servlet.http.HttpServletRequest;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.boot.autoconfigure.condition.AllNestedConditions;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Conditional;
import org.springframework.http.HttpHeaders;
import org.springframework.http.ResponseEntity;
import org.springframework.util.StringUtils;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestMethod;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.servlet.mvc.method.annotation.StreamingResponseBody;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.util.ArrayList;
import java.util.Enumeration;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 分布式任务调度受权控制台同源反向代理控制器（挂载前缀 {@code /admin/ext/job/console/ateng-job}）。
 * <p>
 * 物理拆分为两条严格隔离的边界通道：
 * 1. 静态资源通道（{@link #proxyStaticAsset}）：仅放行白名单静态路径的 {@code GET}/{@code HEAD} 请求并标注
 *    {@link Anonymous}，透传时零身份头、零密钥；
 * 2. 控制面 REST / SSE 通道（{@link #proxyApiRequest}）：强制 {@link SaCheckLogin} 管理端认证，
 *    在请求线程内同步完成实时租户、套餐、六项权限映射与上游连接建立后，再通过 {@link StreamingResponseBody}
 *    零缓冲流式写回浏览器（避免异步线程触碰 Sa-Token / TenantContext ThreadLocal）。
 * </p>
 *
 * @author Ateng
 * @since 2027-01-01
 */
@Slf4j
@RestController
@RequestMapping(ExtJobConsoleProxyController.MOUNT_PREFIX)
@RequiredArgsConstructor
@Conditional(ExtJobConsoleProxyController.RemoteProxyEnabledCondition.class)
public class ExtJobConsoleProxyController {

    /**
     * 控制台反向代理挂载路径前缀
     */
    public static final String MOUNT_PREFIX = SolidExtJobProperties.CONSOLE_PROXY_PREFIX + "/ateng-job";

    private static final int STREAM_BUFFER_SIZE = 4096;

    private final ExtJobConsoleProxyService proxyService;

    /**
     * 代理控制台 HTML 与静态前端构建产物（零身份头、仅只读）。
     *
     * @param request Servlet 请求对象
     * @return 上游静态资源流式响应
     */
    @Anonymous
    @RequestMapping(
            value = {"", "/", "/index.html", "/favicon.svg", "/embed-sdk.js", "/assets/**"},
            method = {RequestMethod.GET, RequestMethod.HEAD}
    )
    public ResponseEntity<StreamingResponseBody> proxyStaticAsset(HttpServletRequest request) {
        ExtJobConsoleProxyService.ProxyHttpRequest proxyReq = toProxyRequest(request, false);
        ExtJobConsoleProxyService.ProxyStreamResponse upstreamResp = proxyService.proxyStatic(proxyReq);
        return toStreamingResponse(upstreamResp);
    }

    /**
     * 代理受权控制面 REST 接口与实时 SSE 日志流（全量强校验管理端会话、租户套餐与六项 RBAC 权限）。
     *
     * @param request Servlet 请求对象
     * @return 上游 API 或 SSE 零缓冲流式响应
     */
    @SaCheckLogin(type = SolidConstants.ADMIN_LOGIN_TYPE)
    @RequestMapping(
            value = {"/api/v1", "/api/v1/**"},
            method = {
                    RequestMethod.GET,
                    RequestMethod.POST,
                    RequestMethod.PUT,
                    RequestMethod.PATCH,
                    RequestMethod.DELETE
            }
    )
    public ResponseEntity<StreamingResponseBody> proxyApiRequest(HttpServletRequest request) {
        ExtJobConsoleProxyService.ProxyHttpRequest proxyReq = toProxyRequest(request, true);
        ExtJobConsoleProxyService.ProxyStreamResponse upstreamResp = proxyService.proxyApi(proxyReq);
        return toStreamingResponse(upstreamResp);
    }

    private ExtJobConsoleProxyService.ProxyHttpRequest toProxyRequest(HttpServletRequest request, boolean readBody) {
        String rawUri = request.getRequestURI();
        String subPath = extractSubPath(request);
        Map<String, List<String>> headers = extractHeaders(request);
        byte[] body = readBody ? readBoundedBody(request) : null;
        return new ExtJobConsoleProxyService.ProxyHttpRequest(
                request.getMethod(),
                subPath,
                rawUri,
                request.getQueryString(),
                headers,
                body
        );
    }

    private ResponseEntity<StreamingResponseBody> toStreamingResponse(
            ExtJobConsoleProxyService.ProxyStreamResponse upstreamResp
    ) {
        HttpHeaders responseHeaders = new HttpHeaders();
        for (Map.Entry<String, List<String>> entry : upstreamResp.headers().entrySet()) {
            responseHeaders.put(entry.getKey(), entry.getValue());
        }

        boolean flushPerChunk = upstreamResp.sse();
        StreamingResponseBody body = outputStream -> {
            try (ExtJobConsoleProxyService.ProxyStreamResponse closable = upstreamResp) {
                InputStream in = closable.bodyStream();
                if (in == null) {
                    return;
                }
                byte[] buffer = new byte[STREAM_BUFFER_SIZE];
                int read;
                while ((read = in.read(buffer)) != -1) {
                    outputStream.write(buffer, 0, read);
                    if (flushPerChunk) {
                        outputStream.flush();
                    }
                }
                outputStream.flush();
            } catch (IOException ex) {
                // 客户端主动断开 SSE 或取消页面加载属常态，仅降级记录调试日志并确保释放上游连接
                log.debug("受权控制台流式写回中止（通常为客户端断开连接）: status={}, sse={}",
                        upstreamResp.statusCode(), flushPerChunk, ex);
            }
        };

        return ResponseEntity.status(upstreamResp.statusCode())
                .headers(responseHeaders)
                .body(body);
    }

    private static String extractSubPath(HttpServletRequest request) {
        String uri = request.getRequestURI();
        String contextPath = request.getContextPath();
        String appPath = (StringUtils.hasText(contextPath) && uri.startsWith(contextPath))
                ? uri.substring(contextPath.length())
                : uri;
        if (!appPath.startsWith(MOUNT_PREFIX)) {
            throw new BusinessException(ExtJobResultCode.INVALID_PROXY_PATH);
        }
        return appPath.substring(MOUNT_PREFIX.length());
    }

    private static Map<String, List<String>> extractHeaders(HttpServletRequest request) {
        Map<String, List<String>> headers = new LinkedHashMap<>();
        Enumeration<String> headerNames = request.getHeaderNames();
        if (headerNames == null) {
            return headers;
        }
        while (headerNames.hasMoreElements()) {
            String name = headerNames.nextElement();
            if (!StringUtils.hasText(name)) {
                continue;
            }
            List<String> values = new ArrayList<>();
            Enumeration<String> valueEnum = request.getHeaders(name);
            while (valueEnum != null && valueEnum.hasMoreElements()) {
                values.add(valueEnum.nextElement());
            }
            headers.put(name, values);
        }
        return headers;
    }

    private static byte[] readBoundedBody(HttpServletRequest request) {
        String method = request.getMethod();
        if ("GET".equalsIgnoreCase(method) || "HEAD".equalsIgnoreCase(method)) {
            return null;
        }
        int contentLength = request.getContentLength();
        if (contentLength > ExtJobConsoleProxyService.MAX_REQUEST_BODY_BYTES) {
            throw new BusinessException(ExtJobResultCode.INVALID_PROXY_PATH, "调度控制面请求体超过 2MB 上限");
        }
        try (InputStream in = request.getInputStream()) {
            ByteArrayOutputStream out = new ByteArrayOutputStream(contentLength > 0 ? contentLength : 1024);
            byte[] buf = new byte[STREAM_BUFFER_SIZE];
            int total = 0;
            int read;
            while ((read = in.read(buf)) != -1) {
                total += read;
                if (total > ExtJobConsoleProxyService.MAX_REQUEST_BODY_BYTES) {
                    throw new BusinessException(ExtJobResultCode.INVALID_PROXY_PATH, "调度控制面请求体超过 2MB 上限");
                }
                out.write(buf, 0, read);
            }
            return out.size() == 0 ? null : out.toByteArray();
        } catch (IOException ex) {
            throw new BusinessException(ExtJobResultCode.INVALID_PROXY_PATH, "读取调度控制面请求体失败", ex);
        }
    }

    /**
     * 组合条件：仅在扩展开启且处于 {@code remote} 模式时注册受权控制台 BFF 反向代理控制器，
     * 防止宿主 {@code @ComponentScan} 在关闭态或内嵌模式下误装配造成依赖缺失或路由冲突。
     */
    static final class RemoteProxyEnabledCondition extends AllNestedConditions {

        RemoteProxyEnabledCondition() {
            super(ConfigurationPhase.PARSE_CONFIGURATION);
        }

        @ConditionalOnProperty(prefix = "ateng.solid.ext.job", name = "enabled", havingValue = "true")
        static class OnEnabled {
        }

        @ConditionalOnProperty(prefix = "ateng.solid.ext.job", name = "mode", havingValue = "remote")
        static class OnRemoteMode {
        }
    }
}
