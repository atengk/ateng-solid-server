package io.github.atengk.solid.ext.pay.support;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.toolkit.support.SFunction;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import io.github.atengk.boot.core.exception.BusinessException;
import io.github.atengk.boot.core.model.PageResult;
import io.github.atengk.solid.common.spi.pay.PayChannelType;
import io.github.atengk.solid.ext.pay.enums.ExtPayResultCode;
import org.springframework.core.env.Environment;
import org.springframework.util.StringUtils;

import java.security.SecureRandom;
import java.util.Base64;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.function.Function;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 支付扩展逻辑商户键命名、高熵令牌生成、回调地址拼接与通用上下文辅助工具（零 Servlet 依赖）。
 *
 * @author Ateng
 * @since 2026-12-17
 */
public final class PayLogicalKeySupport {

    private static final SecureRandom SECURE_RANDOM = new SecureRandom();
    private static final Pattern LOGICAL_KEY_PATTERN =
            Pattern.compile("^extpay:t(\\d+):([a-zA-Z0-9][a-zA-Z0-9._-]{0,63})$");
    private static final Pattern MERCHANT_CODE_PATTERN =
            Pattern.compile("^[a-zA-Z0-9][a-zA-Z0-9._-]{0,63}$");

    private PayLogicalKeySupport() {
    }

    /**
     * 构造租户强隔离的规范逻辑商户键（格式：{@code extpay:t{tenantId}:{merchantCode}}）。
     *
     * @param tenantId     所属租户主键
     * @param merchantCode 租户内唯一商户编码
     * @return 逻辑商户键
     */
    public static String buildLogicalKey(Long tenantId, String merchantCode) {
        if (tenantId == null || tenantId < 0L) {
            throw new IllegalArgumentException("tenantId 必须是非负整数");
        }
        String normalizedCode = trimToNull(merchantCode);
        if (normalizedCode == null || !MERCHANT_CODE_PATTERN.matcher(normalizedCode).matches()) {
            throw new IllegalArgumentException("merchantCode 格式不合法: " + merchantCode);
        }
        return "extpay:t" + tenantId + ":" + normalizedCode;
    }

    /**
     * 严格解析规范逻辑商户键；任何非规范格式返回 {@link Optional#empty()} 杜绝越权或串户。
     *
     * @param logicalKey 待解析路由键
     * @return 解析结果，失败返回空
     */
    public static Optional<ParsedLogicalKey> parseLogicalKey(String logicalKey) {
        String trimmed = trimToNull(logicalKey);
        if (trimmed == null) {
            return Optional.empty();
        }
        Matcher matcher = LOGICAL_KEY_PATTERN.matcher(trimmed);
        if (!matcher.matches()) {
            return Optional.empty();
        }
        try {
            long tenantId = Long.parseLong(matcher.group(1));
            return Optional.of(new ParsedLogicalKey(tenantId, matcher.group(2)));
        } catch (NumberFormatException ex) {
            return Optional.empty();
        }
    }

    /**
     * 校验商户编码格式是否合法（字母或数字开头，允许字母、数字、点、下划线、连字符，长度 1~64）。
     *
     * @param merchantCode 商户编码
     * @return 合法返回 {@code true}
     */
    public static boolean isValidMerchantCode(String merchantCode) {
        String trimmed = trimToNull(merchantCode);
        return trimmed != null && MERCHANT_CODE_PATTERN.matcher(trimmed).matches();
    }

    /**
     * 生成全局高熵 24 位 URL-safe 回调防伪令牌（18 随机字节无填充 Base64URL）。
     *
     * @return 24 位令牌字符串
     */
    public static String generateNotifyToken() {
        byte[] bytes = new byte[18];
        SECURE_RANDOM.nextBytes(bytes);
        return Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);
    }

    /**
     * 生成 MOCK 通道专用 32 字节安全随机 Base64URL 签名密钥。
     *
     * @return Base64URL 随机密钥
     */
    public static String generateMockSecret() {
        byte[] bytes = new byte[32];
        SECURE_RANDOM.nextBytes(bytes);
        return Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);
    }

    /**
     * 将支付渠道枚举映射为公开回调路径段（{@code wechat} / {@code alipay} / {@code mock}）。
     *
     * @param channelType 支付渠道类型
     * @return 小写路径段
     */
    public static String toNotifyChannelSegment(PayChannelType channelType) {
        if (channelType == null) {
            throw new BusinessException(ExtPayResultCode.PAY_CREDENTIAL_FORMAT_INVALID, "支付渠道类型不能为空");
        }
        return switch (channelType) {
            case WECHAT_PAY -> "wechat";
            case ALIPAY -> "alipay";
            case MOCK -> "mock";
        };
    }

    /**
     * 拼接商户对外完整异步回调 URL。
     *
     * @param baseUrl     回调基址
     * @param channelType 支付渠道类型
     * @param notifyToken 24 位回调防伪令牌
     * @return 完整只读回调地址
     */
    public static String buildNotifyUrl(String baseUrl, PayChannelType channelType, String notifyToken) {
        String cleanBase = trimToNull(baseUrl);
        if (cleanBase == null) {
            cleanBase = "";
        }
        while (cleanBase.endsWith("/")) {
            cleanBase = cleanBase.substring(0, cleanBase.length() - 1);
        }
        return cleanBase + "/public/ext/pay/notify/" + toNotifyChannelSegment(channelType) + "/" + notifyToken;
    }

    /**
     * 严格解析支付渠道枚举，未知取值抛出业务异常。
     *
     * @param raw 原始渠道字符串
     * @return {@link PayChannelType}
     */
    public static PayChannelType parseChannelTypeStrict(String raw) {
        String trimmed = trimToNull(raw);
        if (trimmed == null) {
            throw new BusinessException(ExtPayResultCode.PAY_CREDENTIAL_FORMAT_INVALID, "支付渠道类型不能为空");
        }
        try {
            return PayChannelType.valueOf(trimmed.toUpperCase(Locale.ROOT));
        } catch (IllegalArgumentException ex) {
            throw new BusinessException(ExtPayResultCode.PAY_CREDENTIAL_FORMAT_INVALID,
                    "不支持的支付渠道类型: " + trimmed, ex);
        }
    }

    /**
     * 对敏感配置值生成不可逆掩码摘要（仅保留末 4 位或固定星号）。
     *
     * @param secret 敏感原始值
     * @return 脱敏摘要；空值返回 {@code null}
     */
    public static String maskSecret(String secret) {
        String trimmed = trimToNull(secret);
        if (trimmed == null) {
            return null;
        }
        if (trimmed.length() <= 8) {
            return "****";
        }
        return "****" + trimmed.substring(trimmed.length() - 4);
    }

    /**
     * 判断当前 Spring 环境是否激活了生产 Profile（匹配 {@code prod}/{@code production}/{@code prod-*}/{@code prod_*}）。
     *
     * @param environment 运行环境
     * @return {@code true} 表示生产环境
     */
    public static boolean isProductionProfile(Environment environment) {
        if (environment == null) {
            return false;
        }
        for (String profile : environment.getActiveProfiles()) {
            if (!StringUtils.hasText(profile)) {
                continue;
            }
            String lower = profile.trim().toLowerCase(Locale.ROOT);
            if ("prod".equals(lower) || "production".equals(lower)
                    || lower.startsWith("prod-") || lower.startsWith("prod_")) {
                return true;
            }
        }
        return false;
    }

    /**
     * 去除首尾空白并将空串归一化为 {@code null}。
     *
     * @param value 输入文本
     * @return 归一化文本
     */
    public static String trimToNull(String value) {
        if (value == null) {
            return null;
        }
        String trimmed = value.trim();
        return trimmed.isEmpty() ? null : trimmed;
    }

    /**
     * 若关键字非空则附加包含匹配条件。
     *
     * @param wrapper 查询包装器
     * @param column  列引用
     * @param keyword 搜索词
     * @param <T>     实体类型
     */
    public static <T> void applyContainsLike(
            LambdaQueryWrapper<T> wrapper,
            SFunction<T, String> column,
            String keyword
    ) {
        String trimmed = trimToNull(keyword);
        if (trimmed != null) {
            wrapper.like(column, trimmed);
        }
    }

    /**
     * 将 MyBatis-Plus 分页结果映射为统一 {@link PageResult}。
     *
     * @param page   分页实体结果
     * @param mapper 视图转换函数
     * @param <E>    实体类型
     * @param <V>    视图类型
     * @return 标准分页响应
     */
    public static <E, V> PageResult<V> toPageResult(Page<E> page, Function<E, V> mapper) {
        List<V> records = page.getRecords().stream().map(mapper).toList();
        return PageResult.of(records, page.getTotal(), page.getCurrent(), page.getSize());
    }

    /**
     * 解析后的规范逻辑商户键结构。
     *
     * @param tenantId     租户主键
     * @param merchantCode 租户内商户编码
     */
    public record ParsedLogicalKey(Long tenantId, String merchantCode) {
    }
}
