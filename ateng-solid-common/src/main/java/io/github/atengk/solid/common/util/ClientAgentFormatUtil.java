package io.github.atengk.solid.common.util;

import io.github.atengk.boot.core.model.UserAgentInfo;
import io.github.atengk.boot.core.util.UserAgentUtil;

/**
 * 客户端 User-Agent 统一解析与展示粒度格式化工具，确保操作审计与登录审计输出一致的
 * {@code <名称> <版本号>} 指标并满足审计短列长度上限。
 *
 * @author Ateng
 * @since 2026-11-30
 */
public final class ClientAgentFormatUtil {

    /**
     * 操作审计与登录审计 {@code browser}/{@code os} 数据库列统一最大字符长度
     */
    public static final int MAX_CLIENT_METRIC_LENGTH = 64;

    private ClientAgentFormatUtil() {
    }

    /**
     * 解析原始 {@code User-Agent} 并按 {@code <名称> <版本号>} 粒度格式化浏览器与操作系统指标
     * （空值或无法识别时返回 {@code Unknown}）。
     *
     * @param userAgent 原始 User-Agent 请求头（可为空）
     * @return 截断至 {@value #MAX_CLIENT_METRIC_LENGTH} 字符的解析结果快照
     */
    public static ClientAgentSnapshot parse(String userAgent) {
        UserAgentInfo uaInfo = UserAgentUtil.parse(userAgent);
        return new ClientAgentSnapshot(
                formatClientMetric(uaInfo.browser(), uaInfo.browserVersion()),
                formatClientMetric(uaInfo.os(), uaInfo.osVersion())
        );
    }

    /**
     * 优先基于原始 {@code User-Agent} 解析带版本号的浏览器与操作系统；当未采集 {@code userAgent} 时无损回退预设短名。
     *
     * @param userAgent       原始 User-Agent 请求头（可为空）
     * @param fallbackBrowser 未采集 {@code userAgent} 或解析未知时的浏览器回退值（可为空）
     * @param fallbackOs      未采集 {@code userAgent} 或解析未知时的操作系统回退值（可为空）
     * @return 截断至 {@value #MAX_CLIENT_METRIC_LENGTH} 字符的解析结果快照
     */
    public static ClientAgentSnapshot resolveOrFallback(
            String userAgent,
            String fallbackBrowser,
            String fallbackOs
    ) {
        if (hasText(userAgent)) {
            ClientAgentSnapshot parsed = parse(userAgent);
            return new ClientAgentSnapshot(
                    resolveMetricWithFallback(parsed.browser(), fallbackBrowser),
                    resolveMetricWithFallback(parsed.os(), fallbackOs)
            );
        }
        return new ClientAgentSnapshot(
                truncate(fallbackBrowser, MAX_CLIENT_METRIC_LENGTH),
                truncate(fallbackOs, MAX_CLIENT_METRIC_LENGTH)
        );
    }

    /**
     * 将客户端名称与版本号拼接为统一展示串并按 {@value #MAX_CLIENT_METRIC_LENGTH} 字符上限截断。
     *
     * @param name    客户端或操作系统名称
     * @param version 版本号（为空或 {@code Unknown} 时仅保留名称）
     * @return 格式化后的客户端指标串；名称为空时返回 {@code Unknown}
     */
    public static String formatClientMetric(String name, String version) {
        if (!hasText(name)) {
            return UserAgentInfo.UNKNOWN;
        }
        String cleanName = name.trim();
        if (!hasText(version) || UserAgentInfo.UNKNOWN.equalsIgnoreCase(version.trim())) {
            return truncate(cleanName, MAX_CLIENT_METRIC_LENGTH);
        }
        return truncate(cleanName + " " + version.trim(), MAX_CLIENT_METRIC_LENGTH);
    }

    private static String resolveMetricWithFallback(String parsedValue, String fallback) {
        if (UserAgentInfo.UNKNOWN.equals(parsedValue)
                && hasText(fallback)
                && !UserAgentInfo.UNKNOWN.equalsIgnoreCase(fallback.trim())) {
            return truncate(fallback, MAX_CLIENT_METRIC_LENGTH);
        }
        return parsedValue;
    }

    private static boolean hasText(String value) {
        return value != null && !value.isBlank();
    }

    private static String truncate(String value, int maxLength) {
        if (value == null) {
            return null;
        }
        String trimmed = value.trim();
        return trimmed.length() <= maxLength ? trimmed : trimmed.substring(0, maxLength);
    }

    /**
     * 格式化后的客户端浏览器与操作系统快照。
     *
     * @param browser 浏览器名称及版本号（可为空）
     * @param os      操作系统名称及版本号（可为空）
     */
    public record ClientAgentSnapshot(String browser, String os) {
    }
}
