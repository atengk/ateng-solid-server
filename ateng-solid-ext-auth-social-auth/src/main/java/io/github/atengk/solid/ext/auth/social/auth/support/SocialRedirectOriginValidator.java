package io.github.atengk.solid.ext.auth.social.auth.support;

import io.github.atengk.boot.core.exception.BusinessException;
import io.github.atengk.solid.ext.auth.social.api.result.ExtAuthSocialResultCode;
import org.springframework.util.CollectionUtils;
import org.springframework.util.StringUtils;

import java.net.URI;
import java.util.Collection;
import java.util.LinkedHashSet;
import java.util.Locale;
import java.util.Set;

/**
 * 动态授权回调地址（{@code /auth/social/callback}）与站内安全回跳路径校验器，
 * 强制校验精确 {@code scheme://host[:port]} Origin 白名单以杜绝 Open Redirect 与回调劫持。
 *
 * @author Ateng
 * @since 2026-12-08
 */
public class SocialRedirectOriginValidator {

    /**
     * 允许的唯一前端静态社交回调路径
     */
    public static final String CALLBACK_PATH = "/auth/social/callback";

    private static final int MAX_PATH_LENGTH = 512;

    /**
     * 校验动态传入的授权回调地址是否为合法绝对 {@code http(s)} URL、路径严格为 {@code /auth/social/callback}
     * 且 Origin 精确命中允许白名单。
     *
     * @param rawRedirectUri 动态传入的绝对回调地址
     * @param allowedOrigins 配置的允许 Origin 白名单列表
     * @return 归一化后的安全绝对回调地址
     */
    public String validateAndNormalizeCallbackUri(String rawRedirectUri, Collection<String> allowedOrigins) {
        if (!StringUtils.hasText(rawRedirectUri)) {
            throw new BusinessException(ExtAuthSocialResultCode.SOCIAL_REDIRECT_URI_INVALID);
        }
        String trimmed = rawRedirectUri.trim();
        if (trimmed.length() > MAX_PATH_LENGTH || hasControlCharacters(trimmed)) {
            throw new BusinessException(ExtAuthSocialResultCode.SOCIAL_REDIRECT_URI_INVALID);
        }
        URI uri;
        try {
            uri = URI.create(trimmed);
        } catch (IllegalArgumentException ex) {
            throw new BusinessException(ExtAuthSocialResultCode.SOCIAL_REDIRECT_URI_INVALID, ex);
        }
        if (uri.getRawUserInfo() != null || uri.getRawQuery() != null || uri.getRawFragment() != null) {
            throw new BusinessException(ExtAuthSocialResultCode.SOCIAL_REDIRECT_URI_INVALID);
        }
        String origin = normalizeOrigin(uri);
        if (origin == null || !CALLBACK_PATH.equals(uri.getRawPath())) {
            throw new BusinessException(ExtAuthSocialResultCode.SOCIAL_REDIRECT_URI_INVALID);
        }

        Set<String> normalizedWhitelist = normalizeAllowedOrigins(allowedOrigins);
        if (normalizedWhitelist.isEmpty() || !normalizedWhitelist.contains(origin)) {
            throw new BusinessException(ExtAuthSocialResultCode.SOCIAL_REDIRECT_URI_INVALID);
        }
        return origin + CALLBACK_PATH;
    }

    /**
     * 校验可选的登录/绑定成功后站内回跳路径，严格限制为单个 {@code /} 开头的相对路径（或空值返回 {@code null}）。
     *
     * @param rawPostLoginRedirect 原始回跳路径参数
     * @return 合法站内回跳路径或 {@code null}
     */
    public String validatePostLoginRedirect(String rawPostLoginRedirect) {
        if (!StringUtils.hasText(rawPostLoginRedirect)) {
            return null;
        }
        String trimmed = rawPostLoginRedirect.trim();
        if (trimmed.length() > MAX_PATH_LENGTH || hasControlCharacters(trimmed)) {
            throw new BusinessException(ExtAuthSocialResultCode.SOCIAL_REDIRECT_URI_INVALID);
        }
        if (!trimmed.startsWith("/") || trimmed.startsWith("//") || trimmed.startsWith("/\\") || trimmed.contains("\\")) {
            throw new BusinessException(ExtAuthSocialResultCode.SOCIAL_REDIRECT_URI_INVALID);
        }
        String lower = trimmed.toLowerCase(Locale.ROOT);
        if (lower.contains("javascript:") || lower.contains("data:") || lower.contains("vbscript:")) {
            throw new BusinessException(ExtAuthSocialResultCode.SOCIAL_REDIRECT_URI_INVALID);
        }
        String pathOnly = extractPathPart(trimmed);
        for (String segment : pathOnly.split("/")) {
            if ("..".equals(segment)) {
                throw new BusinessException(ExtAuthSocialResultCode.SOCIAL_REDIRECT_URI_INVALID);
            }
        }
        return trimmed;
    }

    /**
     * 判断配置的单个白名单 Origin 项是否满足 {@code http(s)://host[:port]} 且不含通配符或路径残留。
     *
     * @param rawOrigin 配置条目
     * @return 合法返回 {@code true}
     */
    public static boolean isValidOriginEntry(String rawOrigin) {
        if (!StringUtils.hasText(rawOrigin)) {
            return false;
        }
        String trimmed = rawOrigin.trim();
        if (trimmed.contains("*") || hasControlCharacters(trimmed)) {
            return false;
        }
        try {
            URI uri = URI.create(trimmed);
            if (uri.getRawUserInfo() != null
                    || uri.getRawQuery() != null
                    || uri.getRawFragment() != null
                    || (StringUtils.hasText(uri.getRawPath()) && !"/".equals(uri.getRawPath()))) {
                return false;
            }
            return normalizeOrigin(uri) != null;
        } catch (IllegalArgumentException ex) {
            return false;
        }
    }

    private static Set<String> normalizeAllowedOrigins(Collection<String> rawOrigins) {
        if (CollectionUtils.isEmpty(rawOrigins)) {
            return Set.of();
        }
        Set<String> normalized = new LinkedHashSet<>(rawOrigins.size());
        for (String rawOrigin : rawOrigins) {
            if (!isValidOriginEntry(rawOrigin)) {
                continue;
            }
            URI uri = URI.create(rawOrigin.trim());
            String origin = normalizeOrigin(uri);
            if (origin != null) {
                normalized.add(origin);
            }
        }
        return normalized;
    }

    private static String normalizeOrigin(URI uri) {
        String scheme = uri.getScheme();
        String host = uri.getHost();
        if (scheme == null || host == null || host.isBlank()) {
            return null;
        }
        String lowerScheme = scheme.toLowerCase(Locale.ROOT);
        if (!"http".equals(lowerScheme) && !"https".equals(lowerScheme)) {
            return null;
        }
        int port = uri.getPort();
        boolean isDefaultPort = ("http".equals(lowerScheme) && port == 80)
                || ("https".equals(lowerScheme) && port == 443);
        String lowerHost = host.toLowerCase(Locale.ROOT);
        if (port == -1 || isDefaultPort) {
            return lowerScheme + "://" + lowerHost;
        }
        return lowerScheme + "://" + lowerHost + ":" + port;
    }

    private static String extractPathPart(String pathWithQuery) {
        int queryIdx = pathWithQuery.indexOf('?');
        int hashIdx = pathWithQuery.indexOf('#');
        int cut = pathWithQuery.length();
        if (queryIdx >= 0) {
            cut = Math.min(cut, queryIdx);
        }
        if (hashIdx >= 0) {
            cut = Math.min(cut, hashIdx);
        }
        return pathWithQuery.substring(0, cut);
    }

    private static boolean hasControlCharacters(String value) {
        for (int i = 0; i < value.length(); i++) {
            char ch = value.charAt(i);
            if (ch <= 0x1F || ch == 0x7F) {
                return true;
            }
        }
        return false;
    }
}
