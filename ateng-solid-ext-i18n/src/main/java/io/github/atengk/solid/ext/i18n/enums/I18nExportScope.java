package io.github.atengk.solid.ext.i18n.enums;

import io.github.atengk.boot.core.code.CommonResultCode;
import io.github.atengk.boot.core.exception.BusinessException;
import org.springframework.util.StringUtils;

import java.util.Locale;

/**
 * 词条导出范围枚举（刻意不实现 {@code IBaseEnum}）。
 *
 * @author Ateng
 * @since 2026-12-17
 */
public enum I18nExportScope {

    /**
     * 导出当前工作租户合并平台基线后的实际生效词条
     */
    EFFECTIVE,

    /**
     * 仅导出当前工作租户作用域内直接维护的行（平台为基线，租户为覆写及自建词条）
     */
    OVERRIDE_ONLY;

    /**
     * 解析导出范围；为空时默认返回 {@link #EFFECTIVE}。
     *
     * @param raw 原始范围串
     * @return 导出范围
     */
    public static I18nExportScope parseOrDefault(String raw) {
        if (!StringUtils.hasText(raw)) {
            return EFFECTIVE;
        }
        String normalized = raw.trim().toUpperCase(Locale.ROOT);
        for (I18nExportScope scope : values()) {
            if (scope.name().equals(normalized)) {
                return scope;
            }
        }
        throw new BusinessException(CommonResultCode.BAD_REQUEST, "不支持的导出范围: " + raw + "，仅允许 EFFECTIVE 或 OVERRIDE_ONLY");
    }
}
