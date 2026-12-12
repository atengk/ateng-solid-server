package io.github.atengk.solid.ext.open.platform.web;

import io.github.atengk.boot.core.context.TenantContextHolder;
import io.github.atengk.boot.core.exception.BusinessException;
import io.github.atengk.boot.core.model.Result;
import io.github.atengk.boot.core.util.DigestUtil;
import io.github.atengk.boot.core.util.JsonUtil;
import io.github.atengk.boot.web.filter.CachedBodyHttpServletRequest;
import io.github.atengk.boot.web.sign.signer.HmacSha256Signer;
import io.github.atengk.boot.web.sign.util.SignCanonicalUtil;
import io.github.atengk.boot.web.trace.TraceUtil;
import io.github.atengk.boot.web.util.IpUtil;
import io.github.atengk.solid.common.enums.CommonStatusEnum;
import io.github.atengk.solid.common.spi.open.OpenAppContextHolder;
import io.github.atengk.solid.common.spi.open.OpenAppPrincipal;
import io.github.atengk.solid.ext.open.platform.entity.ExtOpenApp;
import io.github.atengk.solid.ext.open.platform.enums.ExtOpenPlatformResultCode;
import io.github.atengk.solid.ext.open.platform.properties.SolidExtOpenPlatformProperties;
import io.github.atengk.solid.ext.open.platform.service.OpenCallLogService;
import io.github.atengk.solid.ext.open.platform.service.OpenCallLogService.OpenCallLogRecord;
import io.github.atengk.solid.ext.open.platform.support.OpenPlatformCacheService;
import io.github.atengk.solid.ext.open.platform.support.OpenPlatformContextSupport;
import io.github.atengk.solid.ext.open.platform.support.OpenPlatformNonceRateLimitSupport;
import io.github.atengk.solid.ext.open.platform.support.OpenPlatformSecretSupport;
import io.github.atengk.solid.system.api.service.RemoteTenantService;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.util.StringUtils;
import org.springframework.web.filter.OncePerRequestFilter;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.time.LocalDateTime;
import java.util.LinkedHashSet;
import java.util.Objects;
import java.util.Set;

/**
 * 入站开放 API（{@code /open/**}）路径级 Fail-Closed 安全认证过滤器。
 * <p>
 * 按固定顺序校验有界请求体上限、必填签名头、应用状态/有效期、工作租户可用性、IP/CIDR 白名单、
 * 时间戳漂移窗、Fail-Closed 防重放 Nonce、主副双密钥 HMAC-SHA256 常量时间验签与单应用动态限流，
 * 并在 {@code finally} 块强制恢复租户上下文、清空应用主体且异步记录调用审计日志（默认未知 AppKey 不落库）。
 * </p>
 *
 * @author Ateng
 * @since 2026-12-12
 */
@Slf4j
public class OpenPlatformAuthFilter extends OncePerRequestFilter {

    /**
     * 入站 AppKey 请求头
     */
    public static final String HEADER_APP_KEY = "X-App-Key";

    /**
     * 入站 Unix 时间戳请求头（支持 10 位秒级或 13 位毫秒级）
     */
    public static final String HEADER_TIMESTAMP = "X-Timestamp";

    /**
     * 入站防重放随机数请求头
     */
    public static final String HEADER_NONCE = "X-Nonce";

    /**
     * 入站 HMAC-SHA256 签名请求头
     */
    public static final String HEADER_SIGNATURE = "X-Signature";

    /**
     * 请求属性：已验权应用主体快照
     */
    public static final String PRINCIPAL_ATTR = OpenPlatformAuthFilter.class.getName() + ".PRINCIPAL";

    /**
     * 请求属性：拦截器反馈的业务状态码（供审计落库使用）
     */
    public static final String AUDIT_BIZ_CODE_ATTR = OpenPlatformAuthFilter.class.getName() + ".AUDIT_BIZ_CODE";

    /**
     * 请求属性：拦截器反馈的失败摘要（供审计落库使用）
     */
    public static final String AUDIT_ERROR_MSG_ATTR = OpenPlatformAuthFilter.class.getName() + ".AUDIT_ERROR_MSG";

    private static final String OPEN_PATH = "/open";
    private static final String OPEN_PATH_PREFIX = "/open/";
    private static final long MILLIS_TIMESTAMP_THRESHOLD = 1_000_000_000_000L;
    private static final HmacSha256Signer HMAC_SIGNER = new HmacSha256Signer();

    private final SolidExtOpenPlatformProperties properties;
    private final OpenPlatformCacheService cacheService;
    private final OpenPlatformNonceRateLimitSupport nonceRateLimitSupport;
    private final OpenCallLogService callLogService;
    private final ObjectProvider<RemoteTenantService> remoteTenantServiceProvider;

    public OpenPlatformAuthFilter(
            SolidExtOpenPlatformProperties properties,
            OpenPlatformCacheService cacheService,
            OpenPlatformNonceRateLimitSupport nonceRateLimitSupport,
            OpenCallLogService callLogService,
            ObjectProvider<RemoteTenantService> remoteTenantServiceProvider
    ) {
        this.properties = properties;
        this.cacheService = cacheService;
        this.nonceRateLimitSupport = nonceRateLimitSupport;
        this.callLogService = callLogService;
        this.remoteTenantServiceProvider = remoteTenantServiceProvider;
    }

    @Override
    protected boolean shouldNotFilter(HttpServletRequest request) {
        String path = resolveEffectivePath(request);
        return !OPEN_PATH.equals(path) && !path.startsWith(OPEN_PATH_PREFIX);
    }

    @Override
    protected void doFilterInternal(
            HttpServletRequest request,
            HttpServletResponse response,
            FilterChain filterChain
    ) throws ServletException, IOException {
        long startNanos = System.nanoTime();
        LocalDateTime occurredAt = LocalDateTime.now();
        String clientIp = safeClientIp(request);
        String requestPath = OpenPlatformContextSupport.truncate(request.getRequestURI(), 512);
        String httpMethod = OpenPlatformContextSupport.trimUpperToNull(request.getMethod());
        String traceId = TraceUtil.getTraceId();

        String appKey = OpenPlatformContextSupport.trimToNull(request.getHeader(HEADER_APP_KEY));
        String timestampHeader = OpenPlatformContextSupport.trimToNull(request.getHeader(HEADER_TIMESTAMP));
        String nonce = OpenPlatformContextSupport.trimToNull(request.getHeader(HEADER_NONCE));
        String signature = OpenPlatformContextSupport.trimToNull(request.getHeader(HEADER_SIGNATURE));

        Long auditTenantId = 0L;
        Long auditAppId = 0L;
        boolean shouldPersistLog = properties.isLogUnknownApp();
        int auditHttpStatus = HttpStatus.OK.value();
        int auditBizCode = HttpStatus.OK.value();
        String auditErrorMsg = null;

        try {
            // 1. 优先校验并缓存有界请求体（超限 1MB 立即返回 400）
            CachedBodyHttpServletRequest wrappedRequest;
            try {
                wrappedRequest = wrapRequestBounded(request);
            } catch (BusinessException ex) {
                auditHttpStatus = HttpStatus.BAD_REQUEST.value();
                auditBizCode = ExtOpenPlatformResultCode.OPEN_BODY_TOO_LARGE.getCode();
                auditErrorMsg = ExtOpenPlatformResultCode.OPEN_BODY_TOO_LARGE.getMsg();
                writeRejectResponse(response, HttpStatus.BAD_REQUEST, ExtOpenPlatformResultCode.OPEN_BODY_TOO_LARGE);
                return;
            }

            // 2. 校验必填签名头是否缺失
            if (appKey == null || timestampHeader == null || nonce == null || signature == null) {
                auditHttpStatus = HttpStatus.UNAUTHORIZED.value();
                auditBizCode = ExtOpenPlatformResultCode.OPEN_AUTH_HEADERS_MISSING.getCode();
                auditErrorMsg = ExtOpenPlatformResultCode.OPEN_AUTH_HEADERS_MISSING.getMsg();
                log.warn("开放平台入站请求缺少必填签名头: method={}, path={}, clientIp={}", httpMethod, requestPath, clientIp);
                writeRejectResponse(response, HttpStatus.UNAUTHORIZED, ExtOpenPlatformResultCode.OPEN_AUTH_HEADERS_MISSING);
                return;
            }

            // 3. 受控忽略租户查找应用（未知 AppKey 默认仅打结构化 WARN 不落库）
            ExtOpenApp app = cacheService.getAppByKey(appKey);
            if (app == null) {
                auditHttpStatus = HttpStatus.UNAUTHORIZED.value();
                auditBizCode = ExtOpenPlatformResultCode.OPEN_APP_NOT_FOUND.getCode();
                auditErrorMsg = ExtOpenPlatformResultCode.OPEN_APP_NOT_FOUND.getMsg();
                log.warn("开放平台入站请求命中未知 AppKey: appKey={}, clientIp={}, path={}", appKey, clientIp, requestPath);
                writeRejectResponse(response, HttpStatus.UNAUTHORIZED, ExtOpenPlatformResultCode.OPEN_APP_NOT_FOUND);
                return;
            }

            auditAppId = app.getId();
            auditTenantId = app.getTenantId() != null ? app.getTenantId() : 0L;
            shouldPersistLog = true;

            // 4. 校验应用启停状态、授权有效期及工作租户可用性
            if (!Objects.equals(app.getStatus(), CommonStatusEnum.NORMAL.getCode())) {
                auditHttpStatus = HttpStatus.FORBIDDEN.value();
                auditBizCode = ExtOpenPlatformResultCode.OPEN_APP_DISABLED.getCode();
                auditErrorMsg = ExtOpenPlatformResultCode.OPEN_APP_DISABLED.getMsg();
                writeRejectResponse(response, HttpStatus.FORBIDDEN, ExtOpenPlatformResultCode.OPEN_APP_DISABLED);
                return;
            }
            if (app.getExpireTime() != null && app.getExpireTime().isBefore(occurredAt)) {
                auditHttpStatus = HttpStatus.FORBIDDEN.value();
                auditBizCode = ExtOpenPlatformResultCode.OPEN_APP_EXPIRED.getCode();
                auditErrorMsg = ExtOpenPlatformResultCode.OPEN_APP_EXPIRED.getMsg();
                writeRejectResponse(response, HttpStatus.FORBIDDEN, ExtOpenPlatformResultCode.OPEN_APP_EXPIRED);
                return;
            }
            if (!isTenantAvailable(auditTenantId)) {
                auditHttpStatus = HttpStatus.FORBIDDEN.value();
                auditBizCode = ExtOpenPlatformResultCode.OPEN_TENANT_UNAVAILABLE.getCode();
                auditErrorMsg = ExtOpenPlatformResultCode.OPEN_TENANT_UNAVAILABLE.getMsg();
                writeRejectResponse(response, HttpStatus.FORBIDDEN, ExtOpenPlatformResultCode.OPEN_TENANT_UNAVAILABLE);
                return;
            }

            // 5. 校验 IP / CIDR 白名单
            if (!OpenPlatformSecretSupport.matchesIpWhitelist(clientIp, app.getIpWhitelist())) {
                auditHttpStatus = HttpStatus.FORBIDDEN.value();
                auditBizCode = ExtOpenPlatformResultCode.OPEN_IP_FORBIDDEN.getCode();
                auditErrorMsg = ExtOpenPlatformResultCode.OPEN_IP_FORBIDDEN.getMsg();
                writeRejectResponse(response, HttpStatus.FORBIDDEN, ExtOpenPlatformResultCode.OPEN_IP_FORBIDDEN);
                return;
            }

            // 6. 校验时间戳漂移时间窗，超窗绝不写入 Nonce 键防恶意过期报文打爆 Redis
            long toleranceSeconds = properties.getTimestampToleranceSeconds();
            if (!isTimestampWithinWindow(timestampHeader, toleranceSeconds)) {
                auditHttpStatus = HttpStatus.UNAUTHORIZED.value();
                auditBizCode = ExtOpenPlatformResultCode.OPEN_TIMESTAMP_EXPIRED.getCode();
                auditErrorMsg = ExtOpenPlatformResultCode.OPEN_TIMESTAMP_EXPIRED.getMsg();
                writeRejectResponse(response, HttpStatus.UNAUTHORIZED, ExtOpenPlatformResultCode.OPEN_TIMESTAMP_EXPIRED);
                return;
            }

            // 7. Fail-Closed 校验 Nonce 防重放
            if (!nonceRateLimitSupport.tryAcquireNonce(appKey, nonce, toleranceSeconds)) {
                auditHttpStatus = HttpStatus.UNAUTHORIZED.value();
                auditBizCode = ExtOpenPlatformResultCode.OPEN_NONCE_REPLAYED.getCode();
                auditErrorMsg = ExtOpenPlatformResultCode.OPEN_NONCE_REPLAYED.getMsg();
                writeRejectResponse(response, HttpStatus.UNAUTHORIZED, ExtOpenPlatformResultCode.OPEN_NONCE_REPLAYED);
                return;
            }

            // 8. 复用底座 SignCanonicalUtil + HmacSha256Signer 执行主密钥与有效副密钥常量时间验签
            if (!verifyDualKeySignature(wrappedRequest, app, timestampHeader, nonce, signature, occurredAt)) {
                auditHttpStatus = HttpStatus.UNAUTHORIZED.value();
                auditBizCode = ExtOpenPlatformResultCode.OPEN_SIGNATURE_INVALID.getCode();
                auditErrorMsg = ExtOpenPlatformResultCode.OPEN_SIGNATURE_INVALID.getMsg();
                writeRejectResponse(response, HttpStatus.UNAUTHORIZED, ExtOpenPlatformResultCode.OPEN_SIGNATURE_INVALID);
                return;
            }

            // 9. 执行单应用动态分钟级限流
            if (!nonceRateLimitSupport.tryAcquireRateLimit(appKey, app.getRateLimitPerMinute())) {
                auditHttpStatus = HttpStatus.TOO_MANY_REQUESTS.value();
                auditBizCode = ExtOpenPlatformResultCode.OPEN_RATE_LIMIT_EXCEEDED.getCode();
                auditErrorMsg = ExtOpenPlatformResultCode.OPEN_RATE_LIMIT_EXCEEDED.getMsg();
                writeRejectResponse(
                        response,
                        HttpStatus.TOO_MANY_REQUESTS,
                        ExtOpenPlatformResultCode.OPEN_RATE_LIMIT_EXCEEDED
                );
                return;
            }

            // 10. 构建不可变应用主体快照并强制锁定应用所属工作租户上下文（无视外部 X-Tenant-Id）
            Set<String> grantedScopes = new LinkedHashSet<>(
                    OpenPlatformContextSupport.parseStringListJson(app.getScopesJson())
            );
            OpenAppPrincipal principal = new OpenAppPrincipal(
                    app.getId(),
                    app.getAppKey(),
                    app.getAppName(),
                    auditTenantId,
                    grantedScopes
            );
            OpenAppContextHolder.set(principal);
            wrappedRequest.setAttribute(PRINCIPAL_ATTR, principal);

            TenantContextHolder.TenantSnapshot outerSnapshot = TenantContextHolder.capture();
            try {
                TenantContextHolder.setTenantId(auditTenantId);
                filterChain.doFilter(wrappedRequest, response);
            } finally {
                TenantContextHolder.restore(outerSnapshot);
            }

            auditHttpStatus = response.getStatus();
            Object attrCode = wrappedRequest.getAttribute(AUDIT_BIZ_CODE_ATTR);
            Object attrMsg = wrappedRequest.getAttribute(AUDIT_ERROR_MSG_ATTR);
            if (attrCode instanceof Integer codeInt) {
                auditBizCode = codeInt;
            } else if (auditHttpStatus >= 400) {
                auditBizCode = auditHttpStatus;
            }
            if (attrMsg instanceof String msgStr) {
                auditErrorMsg = msgStr;
            }
        } finally {
            OpenAppContextHolder.clear();
            if (shouldPersistLog) {
                long durationMs = (System.nanoTime() - startNanos) / 1_000_000L;
                callLogService.recordAsync(new OpenCallLogRecord(
                        auditTenantId,
                        auditAppId,
                        appKey,
                        httpMethod,
                        requestPath,
                        clientIp,
                        auditHttpStatus,
                        auditBizCode,
                        auditErrorMsg,
                        durationMs,
                        traceId,
                        occurredAt
                ));
            }
        }
    }

    private CachedBodyHttpServletRequest wrapRequestBounded(HttpServletRequest request) throws IOException {
        long maxBytes = properties.getMaxBodySize().toBytes();
        if (request instanceof CachedBodyHttpServletRequest existing) {
            byte[] body = existing.getCachedBody();
            if (body != null && body.length > maxBytes) {
                throw new BusinessException(
                        ExtOpenPlatformResultCode.OPEN_BODY_TOO_LARGE,
                        ExtOpenPlatformResultCode.OPEN_BODY_TOO_LARGE.getMsg()
                );
            }
            return existing;
        }
        return new CachedBodyHttpServletRequest(request, properties.getMaxBodySize());
    }

    private boolean isTenantAvailable(Long tenantId) {
        if (tenantId == null || tenantId == 0L) {
            return true;
        }
        RemoteTenantService tenantService = remoteTenantServiceProvider.getIfAvailable();
        if (tenantService == null) {
            return false;
        }
        return tenantService.isTenantAvailable(tenantId);
    }

    private static boolean verifyDualKeySignature(
            CachedBodyHttpServletRequest request,
            ExtOpenApp app,
            String timestamp,
            String nonce,
            String signature,
            LocalDateTime now
    ) {
        byte[] bodyBytes = request.getCachedBody();
        String bodySha256 = (bodyBytes == null || bodyBytes.length == 0)
                ? DigestUtil.sha256Hex("")
                : DigestUtil.sha256Hex(bodyBytes);
        String canonical = SignCanonicalUtil.buildRequestCanonicalString(
                request.getMethod(),
                request.getRequestURI(),
                timestamp,
                nonce,
                request.getParameterMap(),
                bodySha256
        );

        if (StringUtils.hasText(app.getAppSecret()) && HMAC_SIGNER.verify(canonical, signature, app.getAppSecret())) {
            return true;
        }
        if (StringUtils.hasText(app.getSecondarySecret())
                && (app.getSecondarySecretExpireTime() == null || app.getSecondarySecretExpireTime().isAfter(now))) {
            return HMAC_SIGNER.verify(canonical, signature, app.getSecondarySecret());
        }
        return false;
    }

    private static boolean isTimestampWithinWindow(String rawTimestamp, long toleranceSeconds) {
        long parsed;
        try {
            parsed = Long.parseLong(rawTimestamp);
        } catch (NumberFormatException ex) {
            return false;
        }
        if (parsed <= 0L) {
            return false;
        }
        long epochSeconds = parsed >= MILLIS_TIMESTAMP_THRESHOLD ? parsed / 1000L : parsed;
        long nowSeconds = Instant.now().getEpochSecond();
        return Math.abs(nowSeconds - epochSeconds) <= toleranceSeconds;
    }

    private static String safeClientIp(HttpServletRequest request) {
        String ip = IpUtil.getClientIp(request);
        return StringUtils.hasText(ip) ? ip : "0.0.0.0";
    }

    private static String resolveEffectivePath(HttpServletRequest request) {
        String uri = request.getRequestURI();
        String contextPath = request.getContextPath();
        if (StringUtils.hasText(contextPath) && uri != null && uri.startsWith(contextPath)) {
            return uri.substring(contextPath.length());
        }
        return uri != null ? uri : "";
    }

    static void writeRejectResponse(
            HttpServletResponse response,
            HttpStatus status,
            ExtOpenPlatformResultCode resultCode
    ) throws IOException {
        if (response.isCommitted()) {
            return;
        }
        response.setStatus(status.value());
        response.setCharacterEncoding(StandardCharsets.UTF_8.name());
        response.setContentType(MediaType.APPLICATION_JSON_VALUE);
        Result<Void> body = Result.<Void>fail(resultCode).traceId(TraceUtil.getTraceId());
        response.getWriter().write(JsonUtil.toJsonString(body));
        response.getWriter().flush();
    }
}
