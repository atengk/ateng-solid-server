package io.github.atengk.solid.ext.pay.support;

import io.github.atengk.boot.core.exception.BusinessException;
import io.github.atengk.solid.ext.pay.enums.ExtPayResultCode;

import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.security.SecureRandom;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.OffsetDateTime;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.time.format.DateTimeParseException;
import java.util.Arrays;

/**
 * 支付单号/退款单号生成、金额精度强校验、UTF-8 字节截断与跨渠道时间解析工具。
 *
 * @author Ateng
 * @since 2026-12-17
 */
public final class PayNoGenerator {

    private static final SecureRandom SECURE_RANDOM = new SecureRandom();
    private static final char[] ALPHANUM = "0123456789ABCDEFGHIJKLMNOPQRSTUVWXYZ".toCharArray();
    private static final DateTimeFormatter COMPACT_TIME = DateTimeFormatter.ofPattern("yyMMddHHmmss");
    private static final DateTimeFormatter STANDARD_DATE_TIME = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss");

    private PayNoGenerator() {
    }

    /**
     * 生成平台全局唯一支付单号（固定 28 字符，满足微信/支付宝 {@code <= 32} 字节约束）。
     *
     * @param clock 时钟
     * @return 支付单号
     */
    public static String nextPayOrderNo(Clock clock) {
        return generate("PO", clock);
    }

    /**
     * 生成平台全局唯一退款单号（固定 28 字符，满足微信/支付宝 {@code <= 32} 字节约束）。
     *
     * @param clock 时钟
     * @return 退款单号
     */
    public static String nextRefundNo(Clock clock) {
        return generate("RF", clock);
    }

    /**
     * 生成沙箱测试业务单号。
     *
     * @param clock 时钟
     * @return 沙箱业务单号
     */
    public static String nextSandboxBizOrderNo(Clock clock) {
        return generate("SBX", clock);
    }

    private static String generate(String prefix, Clock clock) {
        String ts = LocalDateTime.now(clock != null ? clock : Clock.systemDefaultZone()).format(COMPACT_TIME);
        int randomLen = Math.max(8, 28 - prefix.length() - ts.length());
        StringBuilder sb = new StringBuilder(prefix.length() + ts.length() + randomLen);
        sb.append(prefix).append(ts);
        for (int i = 0; i < randomLen; i++) {
            sb.append(ALPHANUM[SECURE_RANDOM.nextInt(ALPHANUM.length)]);
        }
        return sb.toString();
    }

    /**
     * 校验交易或退款金额必须大于 0 且去尾零后小数位不超过 2 位。
     *
     * @param amount 待校验金额
     * @return 规范化为两位小数的金额
     */
    public static BigDecimal validatePositiveMoney(BigDecimal amount) {
        if (amount == null || amount.compareTo(BigDecimal.ZERO) <= 0) {
            throw new BusinessException(ExtPayResultCode.PAY_AMOUNT_INVALID);
        }
        BigDecimal stripped = amount.stripTrailingZeros();
        if (stripped.scale() > 2) {
            throw new BusinessException(ExtPayResultCode.PAY_AMOUNT_INVALID);
        }
        return amount.setScale(2, java.math.RoundingMode.UNNECESSARY);
    }

    /**
     * 按 UTF-8 字节上限安全截断字符串，避免切断多字节字符。
     *
     * @param input    原始字符串
     * @param maxBytes 最大字节数
     * @return 截断后的字符串；空值原样返回
     */
    public static String truncateUtf8(String input, int maxBytes) {
        if (input == null || maxBytes <= 0) {
            return input == null ? null : "";
        }
        byte[] bytes = input.getBytes(StandardCharsets.UTF_8);
        if (bytes.length <= maxBytes) {
            return input;
        }
        int end = maxBytes;
        // 避免在 UTF-8 续字节（10xxxxxx）处截断
        while (end > 0 && (bytes[end] & 0xC0) == 0x80) {
            end--;
        }
        return new String(Arrays.copyOf(bytes, end), StandardCharsets.UTF_8);
    }

    /**
     * 兼容微信 ISO-8601、支付宝标准时间串及空值的统一本地时间解析器。
     *
     * @param rawTime 原始时间文本
     * @param clock   回退时钟
     * @return 解析后的 {@link LocalDateTime}
     */
    public static LocalDateTime parseChannelTime(String rawTime, Clock clock) {
        Clock effectiveClock = clock != null ? clock : Clock.systemDefaultZone();
        String trimmed = PayLogicalKeySupport.trimToNull(rawTime);
        if (trimmed == null) {
            return LocalDateTime.now(effectiveClock);
        }
        try {
            return OffsetDateTime.parse(trimmed)
                    .atZoneSameInstant(effectiveClock.getZone())
                    .toLocalDateTime();
        } catch (DateTimeParseException ignored) {
            // 继续尝试其他格式
        }
        try {
            return LocalDateTime.parse(trimmed, STANDARD_DATE_TIME);
        } catch (DateTimeParseException ignored) {
            // 继续尝试其他格式
        }
        try {
            return LocalDateTime.parse(trimmed);
        } catch (DateTimeParseException ignored) {
            // 继续尝试 epoch 时间戳
        }
        try {
            long num = Long.parseLong(trimmed);
            Instant instant = trimmed.length() >= 13 ? Instant.ofEpochMilli(num) : Instant.ofEpochSecond(num);
            return LocalDateTime.ofInstant(instant, ZoneId.from(effectiveClock.getZone().getRules().getOffset(instant)));
        } catch (Exception ignored) {
            return LocalDateTime.now(effectiveClock);
        }
    }
}
