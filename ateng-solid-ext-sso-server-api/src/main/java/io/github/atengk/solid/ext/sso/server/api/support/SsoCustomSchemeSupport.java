package io.github.atengk.solid.ext.sso.server.api.support;

import io.github.atengk.solid.ext.sso.server.api.result.ExtSsoServerResultCode;
import org.springframework.util.CollectionUtils;
import org.springframework.util.StringUtils;

import java.net.URI;
import java.util.Collection;
import java.util.Collections;
import java.util.LinkedHashSet;
import java.util.Locale;
import java.util.Set;

/**
 * 统一身份源受控自定义协议（Custom Scheme）白名单校验、黑名单阻断与 Origin 归一化工具。
 * <p>
 * 与网关底座 {@code C27} 及 Web 底座 {@code B97} 保持完全一致的 RFC 3986 协议语法与 23 项永久高危协议黑名单约束，
 * 供环境处理器、认证/存储双壳守卫、客户端配置校验与单体路径级动态 CORS 过滤器共享。
 * </p>
 *
 * @author Ateng
 * @since 2026-12-30
 */
public final class SsoCustomSchemeSupport {

    /**
     * 永久禁止开放的 23 项高危协议黑名单（与网关底座 {@code GatewayCorsPolicy} 1:1 对齐）。
     */
    public static final Set<String> PERMANENTLY_FORBIDDEN_SCHEMES = Set.of(
            "javascript",
            "data",
            "file",
            "blob",
            "vbscript",
            "about",
            "mailto",
            "filesystem",
            "view-source",
            "jar",
            "ftp",
            "ftps",
            "ws",
            "wss",
            "tel",
            "sms",
            "urn",
            "jndi",
            "ldap",
            "ldaps",
            "rmi",
            "gopher",
            "dict"
    );

    private SsoCustomSchemeSupport() {
    }

    /**
     * 判断协议名是否符合 RFC 3986 语法（{@code ALPHA *( ALPHA / DIGIT / "+" / "-" / "." )}）。
     *
     * @param scheme 待校验协议名
     * @return 语法合法返回 {@code true}
     */
    public static boolean isValidSchemeSyntax(String scheme) {
        if (scheme == null || scheme.isEmpty()) {
            return false;
        }
        if (!isAsciiAlpha(scheme.charAt(0))) {
            return false;
        }
        for (int i = 1; i < scheme.length(); i++) {
            char ch = scheme.charAt(i);
            if (!isAsciiAlpha(ch) && !isAsciiDigit(ch) && ch != '+' && ch != '-' && ch != '.') {
                return false;
            }
        }
        return true;
    }

    /**
     * 判断协议名是否命中 23 项永久禁止的高危协议黑名单。
     *
     * @param scheme 待校验协议名
     * @return 命中高危黑名单返回 {@code true}
     */
    public static boolean isForbiddenScheme(String scheme) {
        if (!StringUtils.hasText(scheme)) {
            return false;
        }
        return PERMANENTLY_FORBIDDEN_SCHEMES.contains(scheme.trim().toLowerCase(Locale.ROOT));
    }

    /**
     * 判断协议名是否为标准 Web 协议（{@code http} / {@code https}）。
     *
     * @param scheme 协议名
     * @return 为 {@code http} 或 {@code https} 返回 {@code true}
     */
    public static boolean isStandardWebScheme(String scheme) {
        return "http".equalsIgnoreCase(scheme) || "https".equalsIgnoreCase(scheme);
    }

    /**
     * 校验并归一化 {@code allowed-custom-schemes} 配置列表（支持逗号分隔字符串元素），
     * 任意项违反 RFC 3986 语法、落入标准 Web 协议或命中 23 项高危协议黑名单时立即以 {@code [122020]} Fail-Fast 阻断。
     *
     * @param rawSchemes 原始配置协议集合
     * @return 不可变小写协议白名单集合（未配置时返回空集合）
     * @throws IllegalStateException 配置包含非法语法或高危协议时抛出
     */
    public static Set<String> normalizeAndValidateAllowedCustomSchemes(Collection<String> rawSchemes) {
        if (CollectionUtils.isEmpty(rawSchemes)) {
            return Collections.emptySet();
        }
        Set<String> normalized = new LinkedHashSet<>();
        for (String entry : rawSchemes) {
            if (!StringUtils.hasText(entry)) {
                continue;
            }
            String[] segments = entry.split(",", -1);
            for (String segment : segments) {
                if (!StringUtils.hasText(segment)) {
                    continue;
                }
                if (containsControlChar(segment)) {
                    throw failFast("ateng.solid.ext.sso-server.allowed-custom-schemes 包含非法控制字符");
                }
                String scheme = segment.trim().toLowerCase(Locale.ROOT);
                if (isStandardWebScheme(scheme)) {
                    throw failFast("ateng.solid.ext.sso-server.allowed-custom-schemes 禁止填入标准 Web 协议 "
                            + scheme + "，本地 HTTP 回调请使用 allow-insecure-http-redirect");
                }
                if (!isValidSchemeSyntax(scheme)) {
                    throw failFast("ateng.solid.ext.sso-server.allowed-custom-schemes 包含不符合 RFC 3986 语法的协议: "
                            + segment.trim());
                }
                if (PERMANENTLY_FORBIDDEN_SCHEMES.contains(scheme)) {
                    throw failFast("ateng.solid.ext.sso-server.allowed-custom-schemes 严禁放行高危协议: " + scheme);
                }
                normalized.add(scheme);
            }
        }
        return normalized.isEmpty() ? Collections.emptySet() : Collections.unmodifiableSet(normalized);
    }

    /**
     * 按与网关 {@code GatewayCorsPolicy#normalizeOrigin} 完全对称的口径归一化请求或配置中的 {@code Origin}。
     * <p>
     * 仅接受 {@code http}、{@code https} 或同时通过语法校验、非高危黑名单且命中 {@code allowedCustomSchemes} 的自定义协议；
     * 拒绝 {@code null} 来源、空白/控制字符、用户信息、业务路径、查询串、片段与非法端口。
     * </p>
     *
     * @param rawOrigin            原始 Origin 字符串
     * @param allowedCustomSchemes 已放行的自定义协议集合（可为空）
     * @return 规范化后的 {@code scheme://host[:port]}，非法或未放行时返回 {@code null}
     */
    public static String normalizeOrigin(String rawOrigin, Collection<String> allowedCustomSchemes) {
        if (rawOrigin == null || rawOrigin.isEmpty()) {
            return null;
        }
        for (int i = 0; i < rawOrigin.length(); i++) {
            char ch = rawOrigin.charAt(i);
            if (ch <= 0x20 || ch == 0x7F) {
                return null;
            }
        }
        if ("null".equalsIgnoreCase(rawOrigin)) {
            return null;
        }
        URI uri;
        try {
            uri = URI.create(rawOrigin);
        } catch (IllegalArgumentException ex) {
            return null;
        }
        String rawScheme = uri.getScheme();
        if (rawScheme == null) {
            return null;
        }
        String scheme = rawScheme.toLowerCase(Locale.ROOT);
        if (!"http".equals(scheme) && !"https".equals(scheme)) {
            if (!isSchemeAllowedByCustomList(scheme, allowedCustomSchemes)) {
                return null;
            }
        }
        if (uri.getRawUserInfo() != null || uri.getRawQuery() != null || uri.getRawFragment() != null) {
            return null;
        }
        String rawPath = uri.getRawPath();
        if (rawPath != null && !rawPath.isEmpty() && !"/".equals(rawPath)) {
            return null;
        }
        String host = uri.getHost();
        if (!StringUtils.hasText(host) || isDegenerateDotHost(host)) {
            return null;
        }
        int port = uri.getPort();
        if (port == 0 || port < -1 || port > 65535) {
            return null;
        }
        int effectivePort = (("http".equals(scheme) && port == 80) || ("https".equals(scheme) && port == 443))
                ? -1
                : port;
        String lowerHost = host.toLowerCase(Locale.ROOT);
        return effectivePort > 0 ? (scheme + "://" + lowerHost + ":" + effectivePort) : (scheme + "://" + lowerHost);
    }

    private static boolean isSchemeAllowedByCustomList(String scheme, Collection<String> allowedCustomSchemes) {
        if (PERMANENTLY_FORBIDDEN_SCHEMES.contains(scheme) || !isValidSchemeSyntax(scheme)) {
            return false;
        }
        if (CollectionUtils.isEmpty(allowedCustomSchemes)) {
            return false;
        }
        for (String candidate : allowedCustomSchemes) {
            if (candidate == null || containsControlChar(candidate)) {
                continue;
            }
            String trimmed = candidate.trim();
            if (!trimmed.isEmpty() && scheme.equalsIgnoreCase(trimmed)) {
                return true;
            }
        }
        return false;
    }

    private static boolean isDegenerateDotHost(String host) {
        for (int i = 0; i < host.length(); i++) {
            if (host.charAt(i) != '.') {
                return false;
            }
        }
        return true;
    }

    private static boolean containsControlChar(String value) {
        for (int i = 0; i < value.length(); i++) {
            char ch = value.charAt(i);
            if (ch < 0x20 || ch == 0x7F) {
                return true;
            }
        }
        return false;
    }

    private static boolean isAsciiAlpha(char ch) {
        return (ch >= 'a' && ch <= 'z') || (ch >= 'A' && ch <= 'Z');
    }

    private static boolean isAsciiDigit(char ch) {
        return ch >= '0' && ch <= '9';
    }

    private static IllegalStateException failFast(String reason) {
        return new IllegalStateException("[" + ExtSsoServerResultCode.PROD_SECURITY_CONFIG_INVALID.getCode() + "] " + reason);
    }
}
