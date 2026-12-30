package io.github.atengk.solid.ext.sso.server.storage.support;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.github.atengk.boot.core.exception.BusinessException;
import io.github.atengk.boot.core.util.JsonUtil;
import io.github.atengk.solid.common.constant.SolidConstants;
import io.github.atengk.solid.ext.sso.server.api.result.ExtSsoServerResultCode;
import io.github.atengk.solid.ext.sso.server.api.support.SsoCustomSchemeSupport;
import org.springframework.util.CollectionUtils;
import org.springframework.util.StringUtils;

import java.net.URI;
import java.net.URISyntaxException;
import java.security.SecureRandom;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.regex.Pattern;

/**
 * 统一身份源客户端参数校验、归一化、随机凭据生成与 JSON 数组编解码支撑。
 *
 * @author Ateng
 * @since 2026-12-15
 */
public final class SsoClientValidationSupport {

    public static final String CLIENT_TYPE_CONFIDENTIAL = "CONFIDENTIAL";
    public static final String CLIENT_TYPE_PUBLIC = "PUBLIC";

    public static final String AUTH_METHOD_NONE = "none";
    public static final String AUTH_METHOD_BASIC = "client_secret_basic";
    public static final String AUTH_METHOD_POST = "client_secret_post";

    public static final String GRANT_AUTH_CODE = "authorization_code";
    public static final String GRANT_REFRESH_TOKEN = "refresh_token";
    public static final String GRANT_CLIENT_CREDENTIALS = "client_credentials";

    public static final int MAX_URI_ITEMS = 20;
    public static final int MAX_SCOPE_ITEMS = 30;
    public static final int MAX_SCOPE_LENGTH = 64;
    public static final int MIN_ACCESS_TTL_SECONDS = 60;
    public static final int MAX_ACCESS_TTL_SECONDS = 86_400;
    public static final int MIN_REFRESH_TTL_SECONDS = 300;
    public static final int MAX_REFRESH_TTL_SECONDS = 7_776_000;

    public static final Set<Integer> ALLOWED_GRACE_HOURS = Set.of(0, 1, 6, 24, 72);
    public static final Set<String> ALLOWED_CLIENT_TYPES = Set.of(CLIENT_TYPE_CONFIDENTIAL, CLIENT_TYPE_PUBLIC);
    public static final Set<String> ALLOWED_AUTH_METHODS = Set.of(AUTH_METHOD_NONE, AUTH_METHOD_BASIC, AUTH_METHOD_POST);
    public static final Set<String> ALLOWED_GRANT_TYPES = Set.of(GRANT_AUTH_CODE, GRANT_REFRESH_TOKEN, GRANT_CLIENT_CREDENTIALS);

    private static final String CLIENT_ID_PREFIX = "ssocli_";
    private static final String CLIENT_SECRET_PREFIX = "ssosec_";
    private static final String ALPHANUM = "abcdefghijklmnopqrstuvwxyz0123456789";
    private static final String SECRET_ALPHABET = "ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789-_";
    private static final Pattern CLIENT_ID_PATTERN = Pattern.compile("^[a-zA-Z0-9][a-zA-Z0-9._-]{2,63}$");
    private static final SecureRandom SECURE_RANDOM = new SecureRandom();
    private static final TypeReference<List<String>> STRING_LIST_TYPE = new TypeReference<>() {
    };

    private SsoClientValidationSupport() {
    }

    /**
     * 校验或自动生成 {@code ssocli_} 前缀的全局唯一客户端标识。
     *
     * @param rawClientId 可选自定义客户端标识
     * @return 规范化后的 {@code client_id}
     */
    public static String normalizeOrGenerateClientId(String rawClientId) {
        if (!StringUtils.hasText(rawClientId)) {
            return CLIENT_ID_PREFIX + randomChars(ALPHANUM, 24);
        }
        String trimmed = rawClientId.trim();
        if (!CLIENT_ID_PATTERN.matcher(trimmed).matches()) {
            throw new BusinessException(ExtSsoServerResultCode.CLIENT_CONFIG_INVALID,
                    "client_id 须以字母或数字开头，长度 3~64 位，仅允许字母、数字、点、下划线与短横线");
        }
        return trimmed;
    }

    /**
     * 生成 {@code ssosec_} 前缀的高熵一次性明文客户端密钥。
     *
     * @return 原始明文密钥
     */
    public static String generateClientSecret() {
        return CLIENT_SECRET_PREFIX + randomChars(SECRET_ALPHABET, 32);
    }

    /**
     * 生成安全的客户端密钥脱敏掩码（例如 {@code ssosec_ab****xy}）。
     *
     * @param rawSecret 原始明文密钥
     * @return 掩码字符串
     */
    public static String maskSecret(String rawSecret) {
        if (!StringUtils.hasText(rawSecret)) {
            return null;
        }
        String trimmed = rawSecret.trim();
        String body = trimmed.startsWith(CLIENT_SECRET_PREFIX)
                ? trimmed.substring(CLIENT_SECRET_PREFIX.length())
                : trimmed;
        if (body.length() <= 4) {
            return CLIENT_SECRET_PREFIX + "****";
        }
        return CLIENT_SECRET_PREFIX + body.substring(0, 2) + "****" + body.substring(body.length() - 2);
    }

    /**
     * 校验客户端类型。
     *
     * @param rawType 客户端类型字符串
     * @return 规范化大写类型
     */
    public static String normalizeClientType(String rawType) {
        if (!StringUtils.hasText(rawType)) {
            throw new BusinessException(ExtSsoServerResultCode.CLIENT_CONFIG_INVALID, "clientType 不能为空");
        }
        String upper = rawType.trim().toUpperCase(Locale.ROOT);
        if (!ALLOWED_CLIENT_TYPES.contains(upper)) {
            throw new BusinessException(ExtSsoServerResultCode.CLIENT_CONFIG_INVALID,
                    "clientType 仅允许 CONFIDENTIAL 或 PUBLIC");
        }
        return upper;
    }

    /**
     * 校验并规范化认证方式列表（{@code PUBLIC} 强锁 {@code ["none"]}）。
     *
     * @param clientType 客户端类型
     * @param rawMethods 原始认证方式列表
     * @return 规范化去重列表
     */
    public static List<String> normalizeAuthMethods(String clientType, List<String> rawMethods) {
        if (CLIENT_TYPE_PUBLIC.equals(clientType)) {
            return List.of(AUTH_METHOD_NONE);
        }
        if (CollectionUtils.isEmpty(rawMethods)) {
            return List.of(AUTH_METHOD_BASIC, AUTH_METHOD_POST);
        }
        Set<String> normalized = new LinkedHashSet<>();
        for (String item : rawMethods) {
            if (!StringUtils.hasText(item)) {
                continue;
            }
            String method = item.trim().toLowerCase(Locale.ROOT);
            if (!ALLOWED_AUTH_METHODS.contains(method) || AUTH_METHOD_NONE.equals(method)) {
                throw new BusinessException(ExtSsoServerResultCode.CLIENT_CONFIG_INVALID,
                        "CONFIDENTIAL 客户端仅允许 client_secret_basic / client_secret_post 认证方式");
            }
            normalized.add(method);
        }
        if (normalized.isEmpty()) {
            throw new BusinessException(ExtSsoServerResultCode.CLIENT_CONFIG_INVALID,
                    "至少需要指定一种客户端认证方式");
        }
        return List.copyOf(normalized);
    }

    /**
     * 校验并规范化授权模式列表（{@code PUBLIC} 严禁 {@code client_credentials}）。
     *
     * @param clientType 客户端类型
     * @param rawGrants  原始授权模式列表
     * @return 规范化去重列表
     */
    public static List<String> normalizeGrantTypes(String clientType, List<String> rawGrants) {
        if (CollectionUtils.isEmpty(rawGrants)) {
            throw new BusinessException(ExtSsoServerResultCode.CLIENT_CONFIG_INVALID,
                    "authorizedGrantTypes 不能为空");
        }
        Set<String> normalized = new LinkedHashSet<>();
        for (String item : rawGrants) {
            if (!StringUtils.hasText(item)) {
                continue;
            }
            String grant = item.trim().toLowerCase(Locale.ROOT);
            if (!ALLOWED_GRANT_TYPES.contains(grant)) {
                throw new BusinessException(ExtSsoServerResultCode.CLIENT_CONFIG_INVALID,
                        "不支持的授权模式: " + grant);
            }
            if (CLIENT_TYPE_PUBLIC.equals(clientType) && GRANT_CLIENT_CREDENTIALS.equals(grant)) {
                throw new BusinessException(ExtSsoServerResultCode.CLIENT_CONFIG_INVALID,
                        "公开客户端（PUBLIC）严禁启用 client_credentials 授权模式");
            }
            normalized.add(grant);
        }
        if (normalized.isEmpty()) {
            throw new BusinessException(ExtSsoServerResultCode.CLIENT_CONFIG_INVALID,
                    "authorizedGrantTypes 不能为空");
        }
        return List.copyOf(normalized);
    }

    /**
     * 校验并规范化精确回调地址或登出回调地址数组（上限 20 条，禁通配符与片段，默认不放行自定义协议）。
     *
     * @param rawUris                   原始 URI 列表
     * @param required                  是否必填
     * @param allowInsecureHttpRedirect 是否允许本地回环 HTTP 地址
     * @param fieldLabel                错误提示字段名
     * @return 规范化去重列表
     */
    public static List<String> normalizeExactUris(
            List<String> rawUris,
            boolean required,
            boolean allowInsecureHttpRedirect,
            String fieldLabel
    ) {
        return normalizeExactUris(
                rawUris,
                required,
                allowInsecureHttpRedirect,
                fieldLabel,
                CLIENT_TYPE_CONFIDENTIAL,
                Collections.emptySet()
        );
    }

    /**
     * 校验并规范化精确回调地址或登出回调地址数组（上限 20 条，禁通配符、片段与路径穿越）。
     * <p>
     * 仅当客户端为 {@code PUBLIC} 且协议命中经校验的 {@code allowedCustomSchemes} 时放行自定义 Scheme 回调地址；
     * 机密客户端（{@code CONFIDENTIAL}）注册任意自定义 Scheme 一律以 {@code 122003} 阻断，
     * 未命中白名单或命中高危协议的自定义 Scheme 以 {@code 122004} 阻断。
     * </p>
     *
     * @param rawUris                   原始 URI 列表
     * @param required                  是否必填
     * @param allowInsecureHttpRedirect 是否允许本地回环 HTTP 地址
     * @param fieldLabel                错误提示字段名
     * @param clientType                规范化后的客户端类型（{@code CONFIDENTIAL} / {@code PUBLIC}）
     * @param allowedCustomSchemes      已放行的自定义协议白名单（可为空）
     * @return 规范化去重列表
     */
    public static List<String> normalizeExactUris(
            List<String> rawUris,
            boolean required,
            boolean allowInsecureHttpRedirect,
            String fieldLabel,
            String clientType,
            Set<String> allowedCustomSchemes
    ) {
        if (CollectionUtils.isEmpty(rawUris)) {
            if (required) {
                throw new BusinessException(ExtSsoServerResultCode.CLIENT_REDIRECT_URI_INVALID,
                        fieldLabel + " 不能为空");
            }
            return Collections.emptyList();
        }
        Set<String> safeCustomSchemes = normalizeAllowedSchemeSet(allowedCustomSchemes);
        Set<String> normalized = new LinkedHashSet<>();
        for (String raw : rawUris) {
            if (!StringUtils.hasText(raw)) {
                continue;
            }
            String uriStr = raw.trim();
            if (uriStr.contains("*") || uriStr.contains("#") || hasControlOrWhitespace(uriStr)) {
                throw new BusinessException(ExtSsoServerResultCode.CLIENT_REDIRECT_URI_INVALID,
                        fieldLabel + " 禁止包含通配符、片段标识或空白控制字符: " + uriStr);
            }
            URI parsed = parseUriWithScheme(uriStr, ExtSsoServerResultCode.CLIENT_REDIRECT_URI_INVALID, fieldLabel);
            if (parsed.getRawUserInfo() != null || containsDotDotSegment(parsed.getRawPath())) {
                throw new BusinessException(ExtSsoServerResultCode.CLIENT_REDIRECT_URI_INVALID,
                        fieldLabel + " 禁止包含用户信息或路径穿越段: " + uriStr);
            }
            String scheme = parsed.getScheme().toLowerCase(Locale.ROOT);
            if ("https".equals(scheme)) {
                if (!StringUtils.hasText(parsed.getHost())) {
                    throw new BusinessException(ExtSsoServerResultCode.CLIENT_REDIRECT_URI_INVALID,
                            fieldLabel + " 必须包含有效主机名: " + uriStr);
                }
                normalized.add(uriStr);
            } else if ("http".equals(scheme)) {
                String host = parsed.getHost() != null ? parsed.getHost().toLowerCase(Locale.ROOT) : null;
                if (StringUtils.hasText(host) && allowInsecureHttpRedirect && isLoopbackHost(host)) {
                    normalized.add(uriStr);
                } else {
                    throw new BusinessException(ExtSsoServerResultCode.CLIENT_REDIRECT_URI_INVALID,
                            fieldLabel + " 必须使用 https://（仅开发期允许本地回环 http://）: " + uriStr);
                }
            } else {
                // 非 http/https 的自定义 Scheme 严格仅限 PUBLIC 客户端且必须命中受控白名单
                if (!CLIENT_TYPE_PUBLIC.equals(clientType)) {
                    throw new BusinessException(ExtSsoServerResultCode.CLIENT_CONFIG_INVALID,
                            fieldLabel + " 中机密客户端（CONFIDENTIAL）禁止注册自定义协议回调地址: " + uriStr);
                }
                if (!SsoCustomSchemeSupport.isValidSchemeSyntax(scheme)
                        || SsoCustomSchemeSupport.isForbiddenScheme(scheme)
                        || !safeCustomSchemes.contains(scheme)) {
                    throw new BusinessException(ExtSsoServerResultCode.CLIENT_REDIRECT_URI_INVALID,
                            fieldLabel + " 使用了未在 allowedCustomSchemes 白名单放行的自定义协议: " + uriStr);
                }
                if (parsed.isOpaque()
                        || (!StringUtils.hasText(parsed.getHost())
                        && (!StringUtils.hasText(parsed.getRawPath()) || !parsed.getRawPath().startsWith("/")))) {
                    throw new BusinessException(ExtSsoServerResultCode.CLIENT_REDIRECT_URI_INVALID,
                            fieldLabel + " 自定义协议回调地址必须包含有效主机名或以 / 开头的路径: " + uriStr);
                }
                normalized.add(uriStr);
            }
        }
        if (required && normalized.isEmpty()) {
            throw new BusinessException(ExtSsoServerResultCode.CLIENT_REDIRECT_URI_INVALID,
                    fieldLabel + " 不能为空");
        }
        if (normalized.size() > MAX_URI_ITEMS) {
            throw new BusinessException(ExtSsoServerResultCode.CLIENT_CONFIG_INVALID,
                    fieldLabel + " 数量不能超过 " + MAX_URI_ITEMS + " 条");
        }
        return List.copyOf(normalized);
    }

    /**
     * 校验并规范化 {@code allowed_origins} 数组（上限 20 条，禁通配符、路径、查询串与片段，默认不放行自定义协议）。
     *
     * @param rawOrigins                原始 Origin 列表
     * @param allowInsecureHttpRedirect 是否允许本地回环 HTTP Origin
     * @return 规范化后的 Origin 集合
     */
    public static List<String> normalizeAllowedOrigins(
            List<String> rawOrigins,
            boolean allowInsecureHttpRedirect
    ) {
        return normalizeAllowedOrigins(
                rawOrigins,
                allowInsecureHttpRedirect,
                CLIENT_TYPE_PUBLIC,
                Collections.emptySet()
        );
    }

    /**
     * 校验并规范化 {@code allowed_origins} 数组，并按 {@code allowedCustomSchemes} 放行合法自定义协议 Origin。
     *
     * @param rawOrigins                原始 Origin 列表
     * @param allowInsecureHttpRedirect 是否允许本地回环 HTTP Origin
     * @param allowedCustomSchemes      已放行的自定义协议白名单（可为空）
     * @return 规范化后的 Origin 集合
     */
    public static List<String> normalizeAllowedOrigins(
            List<String> rawOrigins,
            boolean allowInsecureHttpRedirect,
            Set<String> allowedCustomSchemes
    ) {
        return normalizeAllowedOrigins(
                rawOrigins,
                allowInsecureHttpRedirect,
                CLIENT_TYPE_PUBLIC,
                allowedCustomSchemes
        );
    }

    /**
     * 校验并规范化 {@code allowed_origins} 数组（上限 20 条，禁通配符、路径、查询串与片段）。
     * <p>
     * 仅 {@code PUBLIC} 客户端允许注册命中 {@code allowedCustomSchemes} 的自定义协议 Origin（如 {@code tauri://localhost}）；
     * {@code CONFIDENTIAL} 客户端注册自定义协议 Origin 以 {@code 122003} 阻断，未命中白名单或高危自定义协议以 {@code 122004} 阻断。
     * </p>
     *
     * @param rawOrigins                原始 Origin 列表
     * @param allowInsecureHttpRedirect 是否允许本地回环 HTTP Origin
     * @param clientType                规范化后的客户端类型（{@code CONFIDENTIAL} / {@code PUBLIC}）
     * @param allowedCustomSchemes      已放行的自定义协议白名单（可为空）
     * @return 规范化后的 Origin 集合
     */
    public static List<String> normalizeAllowedOrigins(
            List<String> rawOrigins,
            boolean allowInsecureHttpRedirect,
            String clientType,
            Set<String> allowedCustomSchemes
    ) {
        if (CollectionUtils.isEmpty(rawOrigins)) {
            return Collections.emptyList();
        }
        Set<String> safeCustomSchemes = normalizeAllowedSchemeSet(allowedCustomSchemes);
        Set<String> normalized = new LinkedHashSet<>();
        for (String raw : rawOrigins) {
            if (!StringUtils.hasText(raw)) {
                continue;
            }
            String candidate = raw.trim();
            if (candidate.contains("*") || candidate.contains("#") || candidate.contains("?")
                    || hasControlOrWhitespace(candidate)) {
                throw new BusinessException(ExtSsoServerResultCode.CLIENT_ORIGIN_INVALID,
                        "allowed_origins 禁止包含通配符、查询串、片段或空白控制字符: " + candidate);
            }
            URI uri = parseAbsoluteUri(candidate, ExtSsoServerResultCode.CLIENT_ORIGIN_INVALID, "allowed_origins");
            if (uri.getRawUserInfo() != null
                    || (StringUtils.hasText(uri.getRawPath()) && !"/".equals(uri.getRawPath()))) {
                throw new BusinessException(ExtSsoServerResultCode.CLIENT_ORIGIN_INVALID,
                        "allowed_origins 禁止包含用户信息或业务路径: " + candidate);
            }
            int port = uri.getPort();
            if (port == 0 || port < -1 || port > 65535) {
                throw new BusinessException(ExtSsoServerResultCode.CLIENT_ORIGIN_INVALID,
                        "allowed_origins 端口非法: " + candidate);
            }
            String scheme = uri.getScheme().toLowerCase(Locale.ROOT);
            String host = uri.getHost().toLowerCase(Locale.ROOT);
            if ("https".equals(scheme)) {
                // 标准 HTTPS Origin 直接通过
            } else if ("http".equals(scheme)) {
                if (!allowInsecureHttpRedirect || !isLoopbackHost(host)) {
                    throw new BusinessException(ExtSsoServerResultCode.CLIENT_ORIGIN_INVALID,
                            "allowed_origins 必须为 https://（仅允许开发期本地回环 http://）: " + candidate);
                }
            } else {
                if (!CLIENT_TYPE_PUBLIC.equals(clientType)) {
                    throw new BusinessException(ExtSsoServerResultCode.CLIENT_CONFIG_INVALID,
                            "机密客户端（CONFIDENTIAL）禁止在 allowed_origins 注册自定义协议来源: " + candidate);
                }
                if (!SsoCustomSchemeSupport.isValidSchemeSyntax(scheme)
                        || SsoCustomSchemeSupport.isForbiddenScheme(scheme)
                        || !safeCustomSchemes.contains(scheme)) {
                    throw new BusinessException(ExtSsoServerResultCode.CLIENT_REDIRECT_URI_INVALID,
                            "allowed_origins 使用了未在 allowedCustomSchemes 白名单放行的自定义协议: " + candidate);
                }
            }
            boolean defaultPort = port <= 0
                    || ("https".equals(scheme) && port == 443)
                    || ("http".equals(scheme) && port == 80);
            normalized.add(defaultPort ? (scheme + "://" + host) : (scheme + "://" + host + ":" + port));
        }
        if (normalized.size() > MAX_URI_ITEMS) {
            throw new BusinessException(ExtSsoServerResultCode.CLIENT_CONFIG_INVALID,
                    "allowed_origins 数量不能超过 " + MAX_URI_ITEMS + " 条");
        }
        return List.copyOf(normalized);
    }

    /**
     * 校验并规范化 Scope 列表（上限 30 项，单项长度 {@code <= 64}）。
     *
     * @param rawScopes 原始 Scope 列表
     * @return 规范化去重列表
     */
    public static List<String> normalizeScopes(List<String> rawScopes) {
        if (CollectionUtils.isEmpty(rawScopes)) {
            throw new BusinessException(ExtSsoServerResultCode.CLIENT_CONFIG_INVALID, "allowedScopes 不能为空");
        }
        Set<String> normalized = new LinkedHashSet<>();
        for (String item : rawScopes) {
            if (!StringUtils.hasText(item)) {
                continue;
            }
            String scope = item.trim();
            if (scope.length() > MAX_SCOPE_LENGTH || scope.contains(" ")) {
                throw new BusinessException(ExtSsoServerResultCode.CLIENT_CONFIG_INVALID,
                        "Scope 名称非法或超过 64 字符: " + scope);
            }
            normalized.add(scope);
        }
        if (normalized.isEmpty()) {
            throw new BusinessException(ExtSsoServerResultCode.CLIENT_CONFIG_INVALID, "allowedScopes 不能为空");
        }
        if (normalized.size() > MAX_SCOPE_ITEMS) {
            throw new BusinessException(ExtSsoServerResultCode.CLIENT_CONFIG_INVALID,
                    "allowedScopes 数量不能超过 " + MAX_SCOPE_ITEMS + " 个");
        }
        return List.copyOf(normalized);
    }

    /**
     * 校验可选 Logo 地址（仅允许 {@code http://}、{@code https://} 或单斜杠相对路径）。
     *
     * @param rawLogoUrl 原始 Logo URL
     * @return 规范化后的 URL 或 {@code null}
     */
    public static String normalizeLogoUrl(String rawLogoUrl) {
        if (!StringUtils.hasText(rawLogoUrl)) {
            return null;
        }
        String trimmed = rawLogoUrl.trim();
        if (trimmed.length() > 512) {
            throw new BusinessException(ExtSsoServerResultCode.CLIENT_CONFIG_INVALID, "logoUrl 长度不能超过 512 字符");
        }
        if (trimmed.startsWith("/") && !trimmed.startsWith("//")) {
            return trimmed;
        }
        String lower = trimmed.toLowerCase(Locale.ROOT);
        if (lower.startsWith("https://") || lower.startsWith("http://")) {
            return trimmed;
        }
        throw new BusinessException(ExtSsoServerResultCode.CLIENT_CONFIG_INVALID,
                "logoUrl 仅允许 http(s):// 或以 / 开头的相对路径");
    }

    /**
     * 校验客户端级令牌有效期覆写区间。
     *
     * @param accessTtlSeconds  Access Token 寿命（秒，可为空）
     * @param idTtlSeconds      ID Token 寿命（秒，可为空）
     * @param refreshTtlSeconds Refresh Token 寿命（秒，可为空）
     */
    public static void validateTtlBounds(
            Integer accessTtlSeconds,
            Integer idTtlSeconds,
            Integer refreshTtlSeconds
    ) {
        if (accessTtlSeconds != null
                && (accessTtlSeconds < MIN_ACCESS_TTL_SECONDS || accessTtlSeconds > MAX_ACCESS_TTL_SECONDS)) {
            throw new BusinessException(ExtSsoServerResultCode.CLIENT_CONFIG_INVALID,
                    "accessTokenTtlSeconds 须在 60~86400 秒之间");
        }
        if (idTtlSeconds != null
                && (idTtlSeconds < MIN_ACCESS_TTL_SECONDS || idTtlSeconds > MAX_ACCESS_TTL_SECONDS)) {
            throw new BusinessException(ExtSsoServerResultCode.CLIENT_CONFIG_INVALID,
                    "idTokenTtlSeconds 须在 60~86400 秒之间");
        }
        if (refreshTtlSeconds != null
                && (refreshTtlSeconds < MIN_REFRESH_TTL_SECONDS || refreshTtlSeconds > MAX_REFRESH_TTL_SECONDS)) {
            throw new BusinessException(ExtSsoServerResultCode.CLIENT_CONFIG_INVALID,
                    "refreshTokenTtlSeconds 须在 300~7776000 秒之间");
        }
    }

    /**
     * 校验跨租户登录开关（仅平台默认租户 {@code 0} 允许开启）。
     *
     * @param tenantId         客户端归属租户主键
     * @param allowCrossTenant 是否开启跨租户登录
     */
    public static void validateCrossTenantRule(Long tenantId, boolean allowCrossTenant) {
        if (allowCrossTenant && !SolidConstants.PLATFORM_TENANT_ID.equals(tenantId)) {
            throw new BusinessException(ExtSsoServerResultCode.CLIENT_CROSS_TENANT_FORBIDDEN);
        }
    }

    /**
     * 校验密钥轮换宽限小时数。
     *
     * @param graceHours 宽限小时数（空值使用默认宽限期）
     * @param fallback   默认宽限小时数
     * @return 校验后的宽限小时数
     */
    public static int validateGraceHours(Integer graceHours, int fallback) {
        int effective = graceHours != null ? graceHours : fallback;
        if (!ALLOWED_GRACE_HOURS.contains(effective)) {
            throw new BusinessException(ExtSsoServerResultCode.SECRET_GRACE_HOURS_INVALID);
        }
        return effective;
    }

    /**
     * 将字符串列表序列化为 JSON 数组文本。
     *
     * @param values 字符串列表
     * @return JSON 数组字符串（空列表返回 {@code "[]"}）
     */
    public static String toJsonArray(List<String> values) {
        if (CollectionUtils.isEmpty(values)) {
            return "[]";
        }
        try {
            return objectMapper().writeValueAsString(values);
        } catch (Exception ex) {
            throw new IllegalStateException("序列化客户端配置数组失败", ex);
        }
    }

    /**
     * 将 JSON 数组文本反序列化为不可变字符串列表（空串或 null 返回空列表）。
     *
     * @param json JSON 数组文本
     * @return 不可变字符串列表
     */
    public static List<String> fromJsonArray(String json) {
        if (!StringUtils.hasText(json)) {
            return Collections.emptyList();
        }
        try {
            List<String> parsed = objectMapper().readValue(json, STRING_LIST_TYPE);
            return CollectionUtils.isEmpty(parsed) ? Collections.emptyList() : List.copyOf(parsed);
        } catch (Exception ex) {
            throw new IllegalStateException("反序列化客户端配置数组失败", ex);
        }
    }

    private static URI parseUriWithScheme(String raw, ExtSsoServerResultCode errorCode, String label) {
        try {
            URI parsed = new URI(raw);
            if (!StringUtils.hasText(parsed.getScheme())) {
                throw new BusinessException(errorCode, label + " 缺少合法协议头: " + raw);
            }
            return parsed;
        } catch (URISyntaxException ex) {
            throw new BusinessException(errorCode, label + " 地址格式非法: " + raw, ex);
        }
    }

    private static URI parseAbsoluteUri(String raw, ExtSsoServerResultCode errorCode, String label) {
        try {
            URI parsed = new URI(raw);
            if (!StringUtils.hasText(parsed.getScheme()) || !StringUtils.hasText(parsed.getHost())) {
                throw new BusinessException(errorCode, label + " 必须为包含协议与主机名的完整地址: " + raw);
            }
            return parsed;
        } catch (URISyntaxException ex) {
            throw new BusinessException(errorCode, label + " 地址格式非法: " + raw, ex);
        }
    }

    private static Set<String> normalizeAllowedSchemeSet(Set<String> allowedCustomSchemes) {
        if (CollectionUtils.isEmpty(allowedCustomSchemes)) {
            return Collections.emptySet();
        }
        Set<String> safe = new LinkedHashSet<>();
        for (String item : allowedCustomSchemes) {
            if (!StringUtils.hasText(item)) {
                continue;
            }
            String lower = item.trim().toLowerCase(Locale.ROOT);
            if (!SsoCustomSchemeSupport.isStandardWebScheme(lower)
                    && SsoCustomSchemeSupport.isValidSchemeSyntax(lower)
                    && !SsoCustomSchemeSupport.isForbiddenScheme(lower)) {
                safe.add(lower);
            }
        }
        return safe.isEmpty() ? Collections.emptySet() : Collections.unmodifiableSet(safe);
    }

    private static boolean hasControlOrWhitespace(String value) {
        for (int i = 0; i < value.length(); i++) {
            char ch = value.charAt(i);
            if (Character.isISOControl(ch) || Character.isWhitespace(ch)) {
                return true;
            }
        }
        return false;
    }

    private static boolean containsDotDotSegment(String rawPath) {
        if (!StringUtils.hasText(rawPath)) {
            return false;
        }
        String lower = rawPath.toLowerCase(Locale.ROOT);
        return lower.contains("/../")
                || lower.endsWith("/..")
                || "..".equals(lower)
                || lower.startsWith("../")
                || lower.contains("%2e%2e")
                || lower.contains(".%2e")
                || lower.contains("%2e.");
    }

    private static boolean isLoopbackHost(String host) {
        return "localhost".equals(host)
                || "127.0.0.1".equals(host)
                || "::1".equals(host)
                || "[::1]".equals(host);
    }

    private static String randomChars(String alphabet, int length) {
        StringBuilder sb = new StringBuilder(length);
        for (int i = 0; i < length; i++) {
            sb.append(alphabet.charAt(SECURE_RANDOM.nextInt(alphabet.length())));
        }
        return sb.toString();
    }

    private static ObjectMapper objectMapper() {
        return JsonUtil.getObjectMapper();
    }
}
