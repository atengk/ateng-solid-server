package io.github.atengk.solid.ext.open.platform.support;

import io.github.atengk.boot.core.exception.BusinessException;
import io.github.atengk.boot.core.util.JsonUtil;
import io.github.atengk.boot.webhook.core.WebhookHeaderValidator;
import io.github.atengk.boot.webhook.core.WebhookUrlMasker;
import io.github.atengk.boot.webhook.exception.WebhookResultCode;
import io.github.atengk.boot.webhook.model.WebhookEndpoint;
import io.github.atengk.boot.webhook.model.WebhookSecret;
import io.github.atengk.boot.webhook.template.WebhookTemplate;
import io.github.atengk.solid.ext.open.platform.entity.ExtOpenWebhook;
import io.github.atengk.solid.ext.open.platform.enums.ExtOpenPlatformResultCode;
import lombok.extern.slf4j.Slf4j;
import org.springframework.util.CollectionUtils;
import org.springframework.util.StringUtils;

import java.time.Duration;
import java.time.LocalDateTime;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Objects;

/**
 * 出站 Webhook 端点构建、自定义请求头安全校验、URL SSRF 预检与敏感地址脱敏工具（零 Servlet 依赖）。
 *
 * @author Ateng
 * @since 2026-12-12
 */
@Slf4j
public final class OpenWebhookSupport {

    /**
     * 默认单次读取超时毫秒数
     */
    public static final int DEFAULT_TIMEOUT_MS = 5000;

    /**
     * 允许设置的最小超时毫秒数
     */
    public static final int MIN_TIMEOUT_MS = 1000;

    /**
     * 允许设置的最大超时毫秒数
     */
    public static final int MAX_TIMEOUT_MS = 30_000;

    /**
     * 允许配置的自定义请求头上限数量
     */
    public static final int MAX_CUSTOM_HEADER_COUNT = 20;

    /**
     * 自定义请求头 JSON 序列化长度上限
     */
    public static final int MAX_CUSTOM_HEADERS_JSON_LENGTH = 2000;

    /**
     * 目标回调 URL 数据库长度上限
     */
    public static final int MAX_TARGET_URL_LENGTH = 512;

    private OpenWebhookSupport() {
    }

    /**
     * 校验并规范化用户自定义出站 HTTP 请求头，严禁注入保留头、内部穿透头与控制字符。
     *
     * @param rawHeaders 原始请求头键值对（可空）
     * @return 规范化后的有序不可变头映射（空输入返回空映射）
     */
    public static Map<String, String> validateAndNormalizeCustomHeaders(Map<String, String> rawHeaders) {
        if (CollectionUtils.isEmpty(rawHeaders)) {
            return Collections.emptyMap();
        }
        if (rawHeaders.size() > MAX_CUSTOM_HEADER_COUNT) {
            throw new BusinessException(
                    ExtOpenPlatformResultCode.OPEN_CONFIG_PARAM_INVALID,
                    "自定义请求头数量不能超过 " + MAX_CUSTOM_HEADER_COUNT + " 个"
            );
        }
        Map<String, String> trimmed = new LinkedHashMap<>(rawHeaders.size());
        for (Map.Entry<String, String> entry : rawHeaders.entrySet()) {
            String key = OpenPlatformContextSupport.trimToNull(entry.getKey());
            String value = entry.getValue() != null ? entry.getValue().trim() : null;
            if (key == null || value == null) {
                throw new BusinessException(
                        ExtOpenPlatformResultCode.OPEN_CONFIG_PARAM_INVALID,
                        "自定义请求头键名与键值均不能为空"
                );
            }
            trimmed.put(key, value);
        }
        try {
            return WebhookHeaderValidator.mergeAndValidate(Collections.emptyMap(), trimmed);
        } catch (BusinessException | IllegalArgumentException ex) {
            throw new BusinessException(
                    ExtOpenPlatformResultCode.OPEN_CONFIG_PARAM_INVALID,
                    "自定义请求头校验失败: " + ex.getMessage()
            );
        }
    }

    /**
     * 将自定义请求头规范化序列化为 JSON 字符串（无头信息返回 {@code null}）。
     *
     * @param rawHeaders 原始自定义头集合
     * @return JSON 对象文本或 {@code null}
     */
    public static String serializeValidatedCustomHeaders(Map<String, String> rawHeaders) {
        Map<String, String> normalized = validateAndNormalizeCustomHeaders(rawHeaders);
        if (normalized.isEmpty()) {
            return null;
        }
        String json = JsonUtil.toJsonString(normalized);
        if (json.length() > MAX_CUSTOM_HEADERS_JSON_LENGTH) {
            throw new BusinessException(
                    ExtOpenPlatformResultCode.OPEN_CONFIG_PARAM_INVALID,
                    "自定义请求头序列化长度不能超过 " + MAX_CUSTOM_HEADERS_JSON_LENGTH + " 个字符"
            );
        }
        return json;
    }

    /**
     * 解析数据库存储的自定义请求头 JSON（异常或空值安全回落空映射）。
     *
     * @param customHeadersJson JSON 对象字符串
     * @return 自定义请求头只读映射（永不为 {@code null}）
     */
    public static Map<String, String> parseCustomHeadersJson(String customHeadersJson) {
        String trimmed = OpenPlatformContextSupport.trimToNull(customHeadersJson);
        if (trimmed == null) {
            return Collections.emptyMap();
        }
        try {
            Map<String, String> parsed = JsonUtil.parseMap(trimmed, String.class, String.class);
            if (CollectionUtils.isEmpty(parsed)) {
                return Collections.emptyMap();
            }
            return Collections.unmodifiableMap(new LinkedHashMap<>(parsed));
        } catch (Exception ex) {
            return Collections.emptyMap();
        }
    }

    /**
     * 校验并解析单次读取超时毫秒数，空值取默认 5000ms。
     *
     * @param timeoutMs 请求超时毫秒数（可空）
     * @return 合法超时毫秒数
     */
    public static int validateTimeoutMs(Integer timeoutMs) {
        int resolved = timeoutMs != null ? timeoutMs : DEFAULT_TIMEOUT_MS;
        if (resolved < MIN_TIMEOUT_MS || resolved > MAX_TIMEOUT_MS) {
            throw new BusinessException(
                    ExtOpenPlatformResultCode.OPEN_CONFIG_PARAM_INVALID,
                    "Webhook 读取超时须位于 [" + MIN_TIMEOUT_MS + ", " + MAX_TIMEOUT_MS + "] 毫秒范围内"
            );
        }
        return resolved;
    }

    /**
     * 校验并解析最大退避重试次数，空值取全局默认配置。
     *
     * @param maxRetries   请求重试次数（可空）
     * @param defaultValue 全局默认重试次数
     * @return 合法重试次数（0 ~ 5）
     */
    public static int validateMaxRetries(Integer maxRetries, int defaultValue) {
        int resolved = maxRetries != null ? maxRetries : defaultValue;
        if (resolved < 0 || resolved > 5) {
            throw new BusinessException(
                    ExtOpenPlatformResultCode.OPEN_CONFIG_PARAM_INVALID,
                    "Webhook 最大重试次数须位于 [0, 5] 范围内"
            );
        }
        return resolved;
    }

    /**
     * 基于当前基准时间组装底座双密钥签名对象（仅保留未过期副密钥）。
     *
     * @param webhook 订阅端点实体
     * @param now     当前时间
     * @return {@link WebhookSecret}
     */
    public static WebhookSecret buildWebhookSecret(ExtOpenWebhook webhook, LocalDateTime now) {
        if (webhook == null || !StringUtils.hasText(webhook.getWebhookSecret())) {
            return WebhookSecret.empty();
        }
        String primary = webhook.getWebhookSecret().trim();
        String secondary = resolveValidSecondarySecret(webhook, now);
        return StringUtils.hasText(secondary)
                ? WebhookSecret.of(primary, secondary)
                : WebhookSecret.of(primary);
    }

    /**
     * 判断订阅当前是否处于有效副密钥轮换宽限期内。
     *
     * @param webhook 订阅端点实体
     * @param now     当前时间
     * @return 有效副密钥原文或 {@code null}
     */
    public static String resolveValidSecondarySecret(ExtOpenWebhook webhook, LocalDateTime now) {
        if (webhook == null || !StringUtils.hasText(webhook.getSecondarySecret())) {
            return null;
        }
        LocalDateTime expireTime = webhook.getSecondarySecretExpireTime();
        if (expireTime != null && !expireTime.isAfter(now)) {
            return null;
        }
        return webhook.getSecondarySecret().trim();
    }

    /**
     * 构建供 {@link WebhookTemplate} 执行全链路 SSRF 防护与双签名发送的端点描述对象。
     *
     * @param webhook 订阅端点实体
     * @param now     当前时间
     * @return {@link WebhookEndpoint}
     */
    public static WebhookEndpoint buildWebhookEndpoint(ExtOpenWebhook webhook, LocalDateTime now) {
        int timeoutMs = webhook.getTimeoutMs() != null ? Math.max(MIN_TIMEOUT_MS, webhook.getTimeoutMs()) : DEFAULT_TIMEOUT_MS;
        return WebhookEndpoint.builder()
                .endpointId(webhook.getId() != null ? String.valueOf(webhook.getId()) : "0")
                .url(webhook.getTargetUrl())
                .secret(buildWebhookSecret(webhook, now))
                .customHeaders(parseCustomHeadersJson(webhook.getCustomHeadersJson()))
                .readTimeout(Duration.ofMillis(timeoutMs))
                .build();
    }

    /**
     * 在创建或编辑订阅保存前委托底座 {@link WebhookTemplate#validateEndpoint} 执行 SSRF、协议、端口与保留头预检。
     *
     * @param webhookTemplate Webhook 基础设施模板
     * @param targetUrl       回调目标地址
     * @param sampleSecret    有效签名密钥（用于通过端点完整性检查）
     * @param customHeaders   已验证自定义头集合
     * @param timeoutMs       读取超时毫秒数
     * @return 规范化去空白后的目标 URL
     */
    public static String validateEndpointWithTemplate(
            WebhookTemplate webhookTemplate,
            String targetUrl,
            String sampleSecret,
            Map<String, String> customHeaders,
            int timeoutMs
    ) {
        String normalizedUrl = OpenPlatformContextSupport.trimToNull(targetUrl);
        if (normalizedUrl == null || normalizedUrl.length() > MAX_TARGET_URL_LENGTH) {
            throw new BusinessException(
                    ExtOpenPlatformResultCode.OPEN_WEBHOOK_URL_BLOCKED,
                    "Webhook 目标回调 URL 不能为空且长度不能超过 " + MAX_TARGET_URL_LENGTH + " 个字符"
            );
        }
        WebhookEndpoint endpoint = WebhookEndpoint.builder()
                .endpointId("validate-preview")
                .url(normalizedUrl)
                .secret(sampleSecret)
                .customHeaders(customHeaders != null ? customHeaders : Collections.emptyMap())
                .readTimeout(Duration.ofMillis(timeoutMs))
                .build();
        try {
            webhookTemplate.validateEndpoint(endpoint, true);
        } catch (BusinessException ex) {
            Integer code = ex.getCode();
            if (Objects.equals(code, WebhookResultCode.DELIVERY_NETWORK_ERROR.getCode())) {
                // 静态 URL/HTTPS/端口/私网策略与头校验已通过，仅当前公网域名暂时无法从本地 DNS 解析时允许保存；实际投递时仍走 DNS Pinning 硬拦
                log.warn("Webhook 端点预检时域名暂未解析，将在投递阶段继续强校 DNS Pinning: url={}, detail={}",
                        maskTargetUrl(normalizedUrl), ex.getMessage());
                return normalizedUrl;
            }
            if (Objects.equals(code, WebhookResultCode.HEADER_FORBIDDEN.getCode())
                    || Objects.equals(code, WebhookResultCode.INVALID_PARAMETER.getCode())
                    || Objects.equals(code, WebhookResultCode.SECRET_INVALID.getCode())) {
                throw new BusinessException(ExtOpenPlatformResultCode.OPEN_CONFIG_PARAM_INVALID, ex.getMessage());
            }
            throw new BusinessException(ExtOpenPlatformResultCode.OPEN_WEBHOOK_URL_BLOCKED, ex.getMessage());
        }
        return normalizedUrl;
    }

    /**
     * 对目标回调 URL 进行敏感凭据与路径脱敏并截断至安全数据库长度。
     *
     * @param targetUrl 原始回调 URL
     * @return 脱敏并截断后的 URL
     */
    public static String maskTargetUrl(String targetUrl) {
        if (!StringUtils.hasText(targetUrl)) {
            return "";
        }
        String masked = WebhookUrlMasker.maskUrl(targetUrl.trim());
        String truncated = OpenPlatformContextSupport.truncate(masked, MAX_TARGET_URL_LENGTH);
        return truncated != null ? truncated : "";
    }
}
