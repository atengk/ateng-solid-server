package io.github.atengk.solid.ext.i18n.enums;

import io.github.atengk.boot.core.code.CommonResultCode;
import io.github.atengk.boot.core.exception.BusinessException;
import org.springframework.util.StringUtils;

import java.util.Locale;

/**
 * JSON 词条导出格式枚举（刻意不实现 {@code IBaseEnum}）。
 *
 * @author Ateng
 * @since 2026-12-17
 */
public enum I18nJsonExportFormat {

    /**
     * 扁平点分键值对导出
     */
    FLAT,

    /**
     * 按点分隔展开为层级嵌套对象导出
     */
    NESTED;

    /**
     * 解析 JSON 导出格式；为空时默认返回 {@link #FLAT}。
     *
     * @param raw 原始格式串
     * @return 导出格式
     */
    public static I18nJsonExportFormat parseOrDefault(String raw) {
        if (!StringUtils.hasText(raw)) {
            return FLAT;
        }
        String normalized = raw.trim().toUpperCase(Locale.ROOT);
        for (I18nJsonExportFormat format : values()) {
            if (format.name().equals(normalized)) {
                return format;
            }
        }
        throw new BusinessException(CommonResultCode.BAD_REQUEST, "不支持的 JSON 导出格式: " + raw + "，仅允许 FLAT 或 NESTED");
    }
}
