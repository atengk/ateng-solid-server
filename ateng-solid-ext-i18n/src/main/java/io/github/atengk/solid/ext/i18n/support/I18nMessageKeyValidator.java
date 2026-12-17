package io.github.atengk.solid.ext.i18n.support;

import io.github.atengk.boot.core.exception.BusinessException;
import io.github.atengk.solid.ext.i18n.enums.ExtI18nResultCode;
import io.github.atengk.solid.ext.i18n.enums.I18nMessageCategory;
import io.github.atengk.solid.ext.i18n.runtime.properties.SolidExtI18nProperties;
import org.springframework.util.StringUtils;

import java.util.Locale;
import java.util.Set;
import java.util.regex.Pattern;

/**
 * 词条键名正则、原型污染分段阻断、5 类命名空间前缀与译文长度防线校验器（零 Servlet 依赖）。
 *
 * @author Ateng
 * @since 2026-12-17
 */
public final class I18nMessageKeyValidator {

    private static final int DEFAULT_MAX_KEY_LENGTH = 191;
    private static final int DEFAULT_MAX_VALUE_LENGTH = 4000;
    private static final Pattern MESSAGE_KEY_PATTERN = Pattern.compile("^[a-zA-Z0-9][a-zA-Z0-9._-]{0,190}$");
    private static final Set<String> PROTOTYPE_POLLUTION_SEGMENTS = Set.of(
            "__proto__",
            "constructor",
            "prototype"
    );

    private I18nMessageKeyValidator() {
    }

    /**
     * 对单条词条的键名、原型污染段、分类前缀与译文内容执行严格校验（违规直接抛出语义化 {@link BusinessException}）。
     *
     * @param rawKey     原始词条键名
     * @param category   目标分类枚举
     * @param rawValue   原始译文内容
     * @param properties 多语言扩展阈值配置
     * @return 清理后的合法词条键名
     */
    public static String validateStrict(
            String rawKey,
            I18nMessageCategory category,
            String rawValue,
            SolidExtI18nProperties properties
    ) {
        ValidationDiagnostic keyDiag = validateKeyDiagnostic(rawKey, category, properties);
        if (keyDiag != null) {
            throw new BusinessException(keyDiag.resultCode(), keyDiag.message());
        }
        String trimmedKey = rawKey.trim();
        ValidationDiagnostic valueDiag = validateValueDiagnostic(rawValue, properties);
        if (valueDiag != null) {
            throw new BusinessException(valueDiag.resultCode(), valueDiag.message());
        }
        return trimmedKey;
    }

    /**
     * 校验证书片段或嵌套键中的单个路径段是否包含原型污染风险。
     *
     * @param segment 单个键路径段
     * @return 若命中原型污染高危段返回 {@code true}
     */
    public static boolean isPrototypePollutionSegment(String segment) {
        if (!StringUtils.hasText(segment)) {
            return false;
        }
        return PROTOTYPE_POLLUTION_SEGMENTS.contains(segment.trim().toLowerCase(Locale.ROOT));
    }

    /**
     * 对词条键名与所属分类前缀执行非抛异常诊断（供 JSON/Excel 批量导入采集全部错误明细）。
     *
     * @param rawKey     原始词条键名
     * @param category   目标分类（为 {@code null} 时仅校验键名本身）
     * @param properties 多语言扩展阈值配置
     * @return 诊断失败详情，校验通过返回 {@code null}
     */
    public static ValidationDiagnostic validateKeyDiagnostic(
            String rawKey,
            I18nMessageCategory category,
            SolidExtI18nProperties properties
    ) {
        if (!StringUtils.hasText(rawKey)) {
            return new ValidationDiagnostic(ExtI18nResultCode.INVALID_MESSAGE_KEY, "词条键名不能为空");
        }
        String key = rawKey.trim();
        int maxKeyLength = properties != null && properties.getMaxKeyLength() > 0
                ? properties.getMaxKeyLength()
                : DEFAULT_MAX_KEY_LENGTH;
        if (key.length() > maxKeyLength) {
            return new ValidationDiagnostic(
                    ExtI18nResultCode.INVALID_MESSAGE_KEY,
                    "词条键名长度不能超过 " + maxKeyLength + " 个字符"
            );
        }
        if (key.startsWith(".") || key.endsWith(".") || key.contains("..")
                || !MESSAGE_KEY_PATTERN.matcher(key).matches()) {
            return new ValidationDiagnostic(
                    ExtI18nResultCode.INVALID_MESSAGE_KEY,
                    "词条键名格式不合法（须以字母或数字开头，仅允许字母/数字/点/下划线/连字符且禁止首尾点与连续点）"
            );
        }
        String[] segments = key.split("\\.");
        for (String segment : segments) {
            if (isPrototypePollutionSegment(segment)) {
                return new ValidationDiagnostic(
                        ExtI18nResultCode.INVALID_MESSAGE_KEY,
                        "词条键名包含禁止的原型污染危险分段: " + segment
                );
            }
        }
        if (category != null && !category.matchesKeyPrefix(key)) {
            String hint = category == I18nMessageCategory.UI
                    ? "UI 分类禁止占用 error. / menu. / dict. / enum. 内部保留前缀"
                    : category.name() + " 分类必须以 " + category.getRequiredPrefix() + " 开头";
            return new ValidationDiagnostic(ExtI18nResultCode.CATEGORY_PREFIX_MISMATCH, hint);
        }
        return null;
    }

    /**
     * 对译文内容执行非空白与最大长度诊断。
     *
     * @param rawValue   原始译文内容
     * @param properties 多语言扩展阈值配置
     * @return 诊断失败详情，校验通过返回 {@code null}
     */
    public static ValidationDiagnostic validateValueDiagnostic(
            String rawValue,
            SolidExtI18nProperties properties
    ) {
        if (!StringUtils.hasText(rawValue)) {
            return new ValidationDiagnostic(ExtI18nResultCode.INVALID_IMPORT_PAYLOAD, "译文内容不能为空或纯空白");
        }
        int maxValueLength = properties != null && properties.getMaxValueLength() > 0
                ? properties.getMaxValueLength()
                : DEFAULT_MAX_VALUE_LENGTH;
        if (rawValue.length() > maxValueLength) {
            return new ValidationDiagnostic(
                    ExtI18nResultCode.INVALID_IMPORT_PAYLOAD,
                    "译文内容长度不能超过 " + maxValueLength + " 个字符"
            );
        }
        return null;
    }

    /**
     * 键值校验失败诊断信息。
     *
     * @param resultCode 归属语义化业务错码
     * @param message    人类可读中文失败描述
     */
    public record ValidationDiagnostic(ExtI18nResultCode resultCode, String message) {
    }
}
