package io.github.atengk.solid.ext.portal.support;

import io.github.atengk.boot.core.exception.BusinessException;
import io.github.atengk.solid.ext.portal.enums.ExtPortalResultCode;
import org.springframework.util.StringUtils;

import java.net.URI;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.regex.Pattern;

/**
 * 门户域名、站点编码、配色色值、语种码与全站 URL 安全协议白名单统一校验器（零 Servlet 依赖）。
 *
 * @author Ateng
 * @since 2026-12-31
 */
public final class PortalUrlAndDomainValidator {

    private static final Pattern SITE_CODE_PATTERN = Pattern.compile("^[a-z0-9][a-z0-9_-]{1,31}$");
    private static final Pattern LOCALE_PATTERN = Pattern.compile("^[A-Za-z]{2,3}(-[A-Za-z0-9]{2,8})?$");
    private static final Pattern HEX_COLOR_PATTERN = Pattern.compile("^#[0-9A-Fa-f]{6}$");
    private static final Pattern FQDN_LABEL_PATTERN = Pattern.compile("^[a-z0-9](?:[a-z0-9-]{0,61}[a-z0-9])?$");
    private static final Pattern IPV4_PATTERN = Pattern.compile("^\\d{1,3}(\\.\\d{1,3}){3}$");
    private static final Set<String> LOCAL_TEST_TLDS = Set.of("test", "local", "localhost", "example", "invalid");
    private static final Set<String> COLOR_MODES = Set.of("system", "light", "dark");
    private static final List<String> PRESIGNED_QUERY_MARKERS = List.of(
            "x-amz-",
            "signature=",
            "ossaccesskeyid=",
            "x-cos-",
            "x-obs-",
            "x-tos-",
            "expires=",
            "policy=",
            "token=",
            "sign="
    );

    private PortalUrlAndDomainValidator() {
    }

    /**
     * 规范化外部请求主机名（去空白、小写、去端口与尾点）；若含非法控制字符或路径分隔符返回 {@code null}。
     *
     * @param rawHost 原始 {@code Host} / {@code X-Portal-Host} / {@code X-Forwarded-Host} 项
     * @return 规范化小写主机名，或非法时返回 {@code null}
     */
    public static String normalizeIncomingHost(String rawHost) {
        if (!StringUtils.hasText(rawHost)) {
            return null;
        }
        String candidate = rawHost.trim();
        int commaIdx = candidate.indexOf(',');
        if (commaIdx >= 0) {
            candidate = candidate.substring(0, commaIdx).trim();
        }
        if (candidate.isEmpty() || candidate.contains("/") || candidate.contains("\\")
                || candidate.contains("?") || candidate.contains("#") || candidate.contains("@")
                || candidate.chars().anyMatch(ch -> Character.isWhitespace(ch) || Character.isISOControl(ch))) {
            return null;
        }
        // 拒绝方括号 IPv6 字面量作为站点域名
        if (candidate.startsWith("[") || candidate.contains("]")) {
            return null;
        }
        int colonIdx = candidate.indexOf(':');
        if (colonIdx >= 0) {
            String portPart = candidate.substring(colonIdx + 1);
            if (portPart.isEmpty() || !portPart.chars().allMatch(Character::isDigit)) {
                return null;
            }
            candidate = candidate.substring(0, colonIdx);
        }
        while (candidate.endsWith(".")) {
            candidate = candidate.substring(0, candidate.length() - 1);
        }
        String lower = candidate.toLowerCase(Locale.ROOT);
        if (lower.isEmpty() || lower.length() > 253) {
            return null;
        }
        return lower;
    }

    /**
     * 严格校验并规范化待入库的独立绑定域名（标准 RFC 1035/1123 FQDN，禁 IP、禁通配符与 localhost）。
     *
     * @param rawDomain             原始域名
     * @param allowLocalTestDomains 是否放行 {@code .test} / {@code .local} 等保留测试后缀
     * @return 规范化小写域名
     */
    public static String validateBindableDomain(String rawDomain, boolean allowLocalTestDomains) {
        if (!StringUtils.hasText(rawDomain)) {
            throw new BusinessException(ExtPortalResultCode.PORTAL_DOMAIN_INVALID_OR_OCCUPIED, "域名不能为空");
        }
        String trimmed = rawDomain.trim();
        if (trimmed.contains("://") || trimmed.contains(":") || trimmed.contains("/") || trimmed.contains("*")
                || trimmed.contains("?") || trimmed.contains("#")
                || trimmed.chars().anyMatch(ch -> Character.isWhitespace(ch) || Character.isISOControl(ch))) {
            throw new BusinessException(
                    ExtPortalResultCode.PORTAL_DOMAIN_INVALID_OR_OCCUPIED,
                    "域名不得包含协议头、端口、路径、通配符或空白字符"
            );
        }
        while (trimmed.endsWith(".")) {
            trimmed = trimmed.substring(0, trimmed.length() - 1);
        }
        String lower = trimmed.toLowerCase(Locale.ROOT);
        if (lower.isEmpty() || lower.length() > 253 || "localhost".equals(lower) || IPV4_PATTERN.matcher(lower).matches()) {
            throw new BusinessException(
                    ExtPortalResultCode.PORTAL_DOMAIN_INVALID_OR_OCCUPIED,
                    "域名格式非法，禁止绑定 IP 地址或 localhost"
            );
        }
        String[] labels = lower.split("\\.", -1);
        if (labels.length < 2) {
            throw new BusinessException(
                    ExtPortalResultCode.PORTAL_DOMAIN_INVALID_OR_OCCUPIED,
                    "域名必须包含至少两段有效标签（如 www.example.com）"
            );
        }
        for (String label : labels) {
            if (!FQDN_LABEL_PATTERN.matcher(label).matches()) {
                throw new BusinessException(
                        ExtPortalResultCode.PORTAL_DOMAIN_INVALID_OR_OCCUPIED,
                        "域名包含不合法标签: " + label
                );
            }
        }
        String tld = labels[labels.length - 1];
        if (tld.chars().allMatch(Character::isDigit) || tld.length() < 2) {
            throw new BusinessException(
                    ExtPortalResultCode.PORTAL_DOMAIN_INVALID_OR_OCCUPIED,
                    "域名顶级后缀不合法"
            );
        }
        if (LOCAL_TEST_TLDS.contains(tld) && !allowLocalTestDomains) {
            throw new BusinessException(
                    ExtPortalResultCode.PORTAL_DOMAIN_INVALID_OR_OCCUPIED,
                    "当前环境禁止绑定保留测试后缀域名: ." + tld
            );
        }
        return lower;
    }

    /**
     * 校验并规范化站点编码（小写字母、数字、下划线或连字符，长度 2~32）。
     *
     * @param rawSiteCode 原始站点编码
     * @return 规范化小写站点编码
     */
    public static String validateSiteCode(String rawSiteCode) {
        if (!StringUtils.hasText(rawSiteCode)) {
            throw new BusinessException(ExtPortalResultCode.PORTAL_SITE_CODE_INVALID_OR_DUPLICATE, "站点编码不能为空");
        }
        String normalized = rawSiteCode.trim().toLowerCase(Locale.ROOT);
        if (!SITE_CODE_PATTERN.matcher(normalized).matches()) {
            throw new BusinessException(
                    ExtPortalResultCode.PORTAL_SITE_CODE_INVALID_OR_DUPLICATE,
                    "站点编码须由 2~32 位小写字母、数字、下划线或连字符组成，且以字母或数字开头"
            );
        }
        return normalized;
    }

    /**
     * 规范化可选入站兜底站点码；非法格式返回 {@code null}。
     *
     * @param rawSiteCode 原始站点码
     * @return 合法小写站点码或 {@code null}
     */
    public static String normalizeOptionalSiteCode(String rawSiteCode) {
        if (!StringUtils.hasText(rawSiteCode)) {
            return null;
        }
        String normalized = rawSiteCode.trim().toLowerCase(Locale.ROOT);
        return SITE_CODE_PATTERN.matcher(normalized).matches() ? normalized : null;
    }

    /**
     * 校验并规范化 BCP-47 语种编码（如 {@code zh-CN} / {@code en-US}）。
     *
     * @param rawLocale 原始语种编码
     * @return 规范化语种编码
     */
    public static String validateLocaleCode(String rawLocale) {
        if (!StringUtils.hasText(rawLocale)) {
            throw new BusinessException(ExtPortalResultCode.PORTAL_LOCALE_NOT_ENABLED, "语种编码不能为空");
        }
        String trimmed = rawLocale.trim().replace('_', '-');
        if (!LOCALE_PATTERN.matcher(trimmed).matches()) {
            throw new BusinessException(ExtPortalResultCode.PORTAL_LOCALE_NOT_ENABLED, "语种编码格式不合法: " + rawLocale);
        }
        int dashIdx = trimmed.indexOf('-');
        if (dashIdx < 0) {
            return trimmed.toLowerCase(Locale.ROOT);
        }
        String lang = trimmed.substring(0, dashIdx).toLowerCase(Locale.ROOT);
        String region = trimmed.substring(dashIdx + 1).toUpperCase(Locale.ROOT);
        return lang + "-" + region;
    }

    /**
     * 校验可选导航或按钮跳转链接（允许站内相对路径 {@code /...} 禁 {@code //}，或安全 {@code https://}/{@code http://}）。
     *
     * @param rawUrl        原始链接
     * @param allowRelative 是否允许站内相对路径
     * @param required      是否必填
     * @param fieldLabel    字段语义名
     * @return 规范化链接或 {@code null}
     */
    public static String validateSafeLinkUrl(String rawUrl, boolean allowRelative, boolean required, String fieldLabel) {
        if (!StringUtils.hasText(rawUrl)) {
            if (required) {
                throw new BusinessException(ExtPortalResultCode.PORTAL_URL_POLICY_VIOLATED, fieldLabel + "不能为空");
            }
            return null;
        }
        String trimmed = rawUrl.trim();
        if (trimmed.chars().anyMatch(ch -> Character.isISOControl(ch) || Character.isWhitespace(ch))) {
            throw new BusinessException(ExtPortalResultCode.PORTAL_URL_POLICY_VIOLATED, fieldLabel + "包含非法空白或控制字符");
        }
        if (trimmed.startsWith("//")) {
            throw new BusinessException(ExtPortalResultCode.PORTAL_URL_POLICY_VIOLATED, fieldLabel + "禁止使用协议相对路径 //");
        }
        if (trimmed.startsWith("/")) {
            if (!allowRelative) {
                throw new BusinessException(ExtPortalResultCode.PORTAL_URL_POLICY_VIOLATED, fieldLabel + "必须为合法外部链接");
            }
            if (trimmed.contains("..") || trimmed.contains("\\")) {
                throw new BusinessException(ExtPortalResultCode.PORTAL_URL_POLICY_VIOLATED, fieldLabel + "包含非法路径字符");
            }
            return trimmed;
        }
        URI uri;
        try {
            uri = URI.create(trimmed);
        } catch (IllegalArgumentException ex) {
            throw new BusinessException(ExtPortalResultCode.PORTAL_URL_POLICY_VIOLATED, fieldLabel + "链接格式不合法");
        }
        String scheme = uri.getScheme();
        if ((!"https".equalsIgnoreCase(scheme) && !"http".equalsIgnoreCase(scheme))
                || !StringUtils.hasText(uri.getHost())) {
            throw new BusinessException(
                    ExtPortalResultCode.PORTAL_URL_POLICY_VIOLATED,
                    fieldLabel + "仅允许站内相对路径或 http/https 安全协议链接"
            );
        }
        return trimmed;
    }

    /**
     * 校验待持久化的外部 HTTPS 媒体链接（严禁明文 HTTP 与临时预签名查询参数落盘）。
     *
     * @param url        待校验 HTTPS 外链
     * @param fieldLabel 字段语义名
     */
    public static void validatePersistableHttpsMediaUrl(String url, String fieldLabel) {
        URI uri;
        try {
            uri = URI.create(url);
        } catch (IllegalArgumentException ex) {
            throw new BusinessException(ExtPortalResultCode.PORTAL_URL_POLICY_VIOLATED, fieldLabel + "外链格式不合法");
        }
        if (!"https".equalsIgnoreCase(uri.getScheme()) || !StringUtils.hasText(uri.getHost())) {
            throw new BusinessException(ExtPortalResultCode.PORTAL_URL_POLICY_VIOLATED, fieldLabel + "媒体外链仅允许合法 HTTPS 协议");
        }
        String rawQuery = uri.getRawQuery();
        if (StringUtils.hasText(rawQuery)) {
            String lowerQuery = rawQuery.toLowerCase(Locale.ROOT);
            for (String marker : PRESIGNED_QUERY_MARKERS) {
                if (lowerQuery.contains(marker)) {
                    throw new BusinessException(
                            ExtPortalResultCode.PORTAL_URL_POLICY_VIOLATED,
                            fieldLabel + "严禁持久化临时预签名 URL，请提交原始对象键"
                    );
                }
            }
        }
    }

    /**
     * 校验可选主题主色（{@code #RRGGBB}）。
     *
     * @param rawColor 原始色值
     * @return 规范化大写色值或 {@code null}
     */
    public static String validateOptionalHexColor(String rawColor) {
        if (!StringUtils.hasText(rawColor)) {
            return null;
        }
        String trimmed = rawColor.trim();
        if (!HEX_COLOR_PATTERN.matcher(trimmed).matches()) {
            throw new BusinessException(ExtPortalResultCode.PORTAL_URL_POLICY_VIOLATED, "主题主色必须为 #RRGGBB 六位十六进制格式");
        }
        return trimmed.toUpperCase(Locale.ROOT);
    }

    /**
     * 校验配色模式（{@code system} / {@code light} / {@code dark}）。
     *
     * @param rawMode 原始模式
     * @return 规范化小写配色模式
     */
    public static String normalizeColorMode(String rawMode) {
        if (!StringUtils.hasText(rawMode)) {
            return "system";
        }
        String lower = rawMode.trim().toLowerCase(Locale.ROOT);
        if (!COLOR_MODES.contains(lower)) {
            throw new BusinessException(ExtPortalResultCode.PORTAL_URL_POLICY_VIOLATED, "默认配色模式仅支持 system、light、dark");
        }
        return lower;
    }
}
