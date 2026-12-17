package io.github.atengk.solid.ext.i18n.enums;

import io.github.atengk.boot.core.code.CommonResultCode;
import io.github.atengk.boot.core.exception.BusinessException;
import org.springframework.util.StringUtils;

import java.util.Locale;

/**
 * 词条合并视图来源枚举（刻意不实现 {@code IBaseEnum}）。
 *
 * @author Ateng
 * @since 2026-12-17
 */
public enum I18nMessageSource {

    /**
     * 平台基线词条（{@code tenant_id = 0}，当前租户未覆写）
     */
    PLATFORM,

    /**
     * 租户对平台基线键执行的覆写词条（同时存在平台行与当前租户行）
     */
    OVERRIDE,

    /**
     * 租户自建专属词条（仅存在于当前业务租户作用域）
     */
    TENANT_ONLY;

    /**
     * 解析可选来源过滤条件；为空时返回 {@code null}。
     *
     * @param raw 原始来源标识
     * @return 来源枚举或 {@code null}
     */
    public static I18nMessageSource parseOptional(String raw) {
        if (!StringUtils.hasText(raw)) {
            return null;
        }
        String normalized = raw.trim().toUpperCase(Locale.ROOT);
        for (I18nMessageSource source : values()) {
            if (source.name().equals(normalized)) {
                return source;
            }
        }
        throw new BusinessException(CommonResultCode.BAD_REQUEST, "不支持的词条来源类型: " + raw);
    }
}
