package io.github.atengk.solid.ext.portal.controller;

import io.github.atengk.boot.web.properties.WebProperties;
import io.github.atengk.boot.web.util.IpUtil;
import io.github.atengk.solid.ext.portal.support.PortalRequestContext;
import io.github.atengk.solid.ext.portal.support.PortalUrlAndDomainValidator;
import jakarta.servlet.http.HttpServletRequest;
import lombok.RequiredArgsConstructor;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.util.CollectionUtils;
import org.springframework.util.StringUtils;

import java.net.InetAddress;
import java.net.UnknownHostException;
import java.util.List;

/**
 * 公开门户请求 Web 边界上下文提取器（唯一允许接触 {@link HttpServletRequest} 的解析入口）。
 * <p>
 * 仅当当前物理直连对端 IP（{@code remoteAddr}）为本机回环地址或命中 {@code ateng.boot.web.trusted-proxies}
 * 配置的授信代理 IP/CIDR 网段时，才按 {@code X-Portal-Host ➔ X-Forwarded-Host 首项 ➔ Host} 顺序提取主机名；
 * 非授信公网直连一律忽略所有转发主机头，仅采信原生 HTTP {@code Host} 头。
 * </p>
 *
 * @author Ateng
 * @since 2026-12-31
 */
@RequiredArgsConstructor
public class PortalHostExtractor {

    /**
     * SSR 节点内网回源专用规范外网主机名请求头
     */
    public static final String HEADER_X_PORTAL_HOST = "X-Portal-Host";

    /**
     * 反向代理标准转发主机名请求头
     */
    public static final String HEADER_X_FORWARDED_HOST = "X-Forwarded-Host";

    /**
     * 受控兜底站点编码只读请求头
     */
    public static final String HEADER_X_PORTAL_SITE_CODE = "X-Portal-Site-Code";

    /**
     * 显式语种请求头
     */
    public static final String HEADER_X_LOCALE = "X-Locale";

    private final ObjectProvider<WebProperties> webPropertiesProvider;

    /**
     * 从当前 HTTP 请求中提取规范化只读上下文对象并传递至无 Servlet 依赖的业务层。
     *
     * @param request      当前 HTTP 请求
     * @param queryLocale  查询参数 {@code locale}
     * @param querySiteCode 查询参数 {@code siteCode}
     * @param previewToken 查询参数 {@code previewToken}
     * @return 不可变 {@link PortalRequestContext}
     */
    public PortalRequestContext extract(
            HttpServletRequest request,
            String queryLocale,
            String querySiteCode,
            String previewToken
    ) {
        if (request == null) {
            return new PortalRequestContext(null, querySiteCode, queryLocale, previewToken, null);
        }
        String remoteAddr = request.getRemoteAddr();
        boolean trustedPeer = isTrustedProxyPeer(remoteAddr);

        String rawHost;
        if (trustedPeer) {
            rawHost = firstNonBlank(
                    request.getHeader(HEADER_X_PORTAL_HOST),
                    request.getHeader(HEADER_X_FORWARDED_HOST),
                    request.getHeader("Host")
            );
        } else {
            // 非授信直连物理忽略伪造转发头，仅采信原生 Host
            rawHost = request.getHeader("Host");
        }
        String normalizedHost = PortalUrlAndDomainValidator.normalizeIncomingHost(rawHost);

        String rawSiteCode = firstNonBlank(request.getHeader(HEADER_X_PORTAL_SITE_CODE), querySiteCode);
        String explicitLocale = firstNonBlank(queryLocale, request.getHeader(HEADER_X_LOCALE));
        String clientIp = IpUtil.getClientIp(request);
        String trimmedPreview = StringUtils.hasText(previewToken) ? previewToken.trim() : null;

        return new PortalRequestContext(normalizedHost, rawSiteCode, explicitLocale, trimmedPreview, clientIp);
    }

    /**
     * 判断物理直连对端地址是否为本机回环地址或命中全局授信代理 CIDR 列表。
     *
     * @param remoteAddr 物理直连 IP
     * @return 授信代理返回 {@code true}
     */
    public boolean isTrustedProxyPeer(String remoteAddr) {
        if (!StringUtils.hasText(remoteAddr)) {
            return false;
        }
        String peer = remoteAddr.trim();
        if (isLoopbackAddress(peer)) {
            return true;
        }
        WebProperties webProps = webPropertiesProvider != null ? webPropertiesProvider.getIfAvailable() : null;
        if (webProps == null || CollectionUtils.isEmpty(webProps.getTrustedProxies())) {
            return false;
        }
        List<String> trustedList = webProps.getTrustedProxies();
        for (String rule : trustedList) {
            if (matchesIpOrCidr(peer, rule)) {
                return true;
            }
        }
        return false;
    }

    private static boolean isLoopbackAddress(String rawIp) {
        if ("127.0.0.1".equals(rawIp) || "::1".equals(rawIp) || "0:0:0:0:0:0:0:1".equals(rawIp)) {
            return true;
        }
        try {
            return InetAddress.getByName(rawIp).isLoopbackAddress();
        } catch (UnknownHostException ex) {
            return false;
        }
    }

    private static boolean matchesIpOrCidr(String peerIp, String rule) {
        if (!StringUtils.hasText(rule)) {
            return false;
        }
        String trimmed = rule.trim();
        if (!trimmed.contains("/")) {
            return trimmed.equalsIgnoreCase(peerIp);
        }
        int slashIdx = trimmed.indexOf('/');
        String networkPart = trimmed.substring(0, slashIdx).trim();
        String prefixPart = trimmed.substring(slashIdx + 1).trim();
        try {
            int prefixLength = Integer.parseInt(prefixPart);
            byte[] peerBytes = InetAddress.getByName(peerIp).getAddress();
            byte[] netBytes = InetAddress.getByName(networkPart).getAddress();
            if (peerBytes.length != netBytes.length) {
                return false;
            }
            int maxBits = peerBytes.length * 8;
            if (prefixLength < 0 || prefixLength > maxBits) {
                return false;
            }
            int fullBytes = prefixLength / 8;
            int remainingBits = prefixLength % 8;
            for (int i = 0; i < fullBytes; i++) {
                if (peerBytes[i] != netBytes[i]) {
                    return false;
                }
            }
            if (remainingBits > 0) {
                int mask = 0xFF << (8 - remainingBits);
                return (peerBytes[fullBytes] & mask) == (netBytes[fullBytes] & mask);
            }
            return true;
        } catch (NumberFormatException | UnknownHostException ex) {
            return false;
        }
    }

    private static String firstNonBlank(String... values) {
        for (String value : values) {
            if (StringUtils.hasText(value)) {
                return value.trim();
            }
        }
        return null;
    }
}
