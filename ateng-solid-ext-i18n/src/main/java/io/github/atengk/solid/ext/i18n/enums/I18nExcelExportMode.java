package io.github.atengk.solid.ext.i18n.enums;

import io.github.atengk.boot.core.code.CommonResultCode;
import io.github.atengk.boot.core.exception.BusinessException;
import org.springframework.util.StringUtils;

import java.util.Locale;

/**
 * Excel 导出模式枚举（刻意不实现 {@code IBaseEnum}）。
 *
 * @author Ateng
 * @since 2026-12-17
 */
public enum I18nExcelExportMode {

    /**
     * 导出当前筛选命中的全量词条
     */
    ALL,

    /**
     * 仅筛选目标语种缺失或空白词条，预填基准语种原文并留空目标译文列生成待补译模板
     */
    MISSING_TEMPLATE;

    /**
     * 解析 Excel 导出模式；为空时默认返回 {@link #ALL}。
     *
     * @param raw 原始模式串
     * @return Excel 导出模式
     */
    public static I18nExcelExportMode parseOrDefault(String raw) {
        if (!StringUtils.hasText(raw)) {
            return ALL;
        }
        String normalized = raw.trim().toUpperCase(Locale.ROOT);
        for (I18nExcelExportMode mode : values()) {
            if (mode.name().equals(normalized)) {
                return mode;
            }
        }
        throw new BusinessException(CommonResultCode.BAD_REQUEST, "不支持的 Excel 导出模式: " + raw + "，仅允许 ALL 或 MISSING_TEMPLATE");
    }
}
