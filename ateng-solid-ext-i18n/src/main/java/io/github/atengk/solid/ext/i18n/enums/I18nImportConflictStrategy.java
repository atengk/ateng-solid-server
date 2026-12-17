package io.github.atengk.solid.ext.i18n.enums;

import io.github.atengk.boot.core.code.CommonResultCode;
import io.github.atengk.boot.core.exception.BusinessException;
import org.springframework.util.StringUtils;

import java.util.Locale;

/**
 * 批量词条导入冲突处理策略枚举（刻意不实现 {@code IBaseEnum}）。
 *
 * @author Ateng
 * @since 2026-12-17
 */
public enum I18nImportConflictStrategy {

    /**
     * 覆盖当前作用域下已存在键的译文、分类、状态与备注（默认策略）
     */
    OVERWRITE,

    /**
     * 跳过当前作用域下已存在键，仅写入缺失键
     */
    SKIP;

    /**
     * 解析导入冲突策略；为空时默认返回 {@link #OVERWRITE}。
     *
     * @param raw 原始策略串
     * @return 冲突处理策略
     */
    public static I18nImportConflictStrategy parseOrDefault(String raw) {
        if (!StringUtils.hasText(raw)) {
            return OVERWRITE;
        }
        String normalized = raw.trim().toUpperCase(Locale.ROOT);
        for (I18nImportConflictStrategy strategy : values()) {
            if (strategy.name().equals(normalized)) {
                return strategy;
            }
        }
        throw new BusinessException(CommonResultCode.BAD_REQUEST, "不支持的导入冲突策略: " + raw + "，仅允许 OVERWRITE 或 SKIP");
    }
}
