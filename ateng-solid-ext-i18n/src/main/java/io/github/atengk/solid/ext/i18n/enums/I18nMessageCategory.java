package io.github.atengk.solid.ext.i18n.enums;

import io.github.atengk.boot.core.exception.BusinessException;
import org.springframework.util.StringUtils;

import java.util.List;
import java.util.Locale;

/**
 * 动态多语言词条分类正交枚举（刻意不实现 {@code IBaseEnum} 以避免污染内核系统枚举字典接口）。
 *
 * @author Ateng
 * @since 2026-12-17
 */
public enum I18nMessageCategory {

    /**
     * 前端公开 UI 界面文案（禁止占用 {@code error.}/{@code menu.}/{@code dict.}/{@code enum.} 内部前缀）
     */
    UI(null),

    /**
     * 业务错误码动态文案（必须以 {@code error.} 开头）
     */
    ERROR("error."),

    /**
     * 动态菜单标题文案（必须以 {@code menu.} 开头）
     */
    MENU("menu."),

    /**
     * 动态数据字典标签文案（必须以 {@code dict.} 开头）
     */
    DICT("dict."),

    /**
     * 静态枚举字典标签文案（必须以 {@code enum.} 开头）
     */
    ENUM("enum.");

    private static final List<String> RESERVED_BACKEND_PREFIXES = List.of("error.", "menu.", "dict.", "enum.");

    private final String requiredPrefix;

    I18nMessageCategory(String requiredPrefix) {
        this.requiredPrefix = requiredPrefix;
    }

    /**
     * 获取该分类强制要求的键名前缀（{@link #UI} 返回 {@code null}）。
     *
     * @return 强制前缀或 {@code null}
     */
    public String getRequiredPrefix() {
        return requiredPrefix;
    }

    /**
     * 判断给定词条键是否符合当前分类命名空间前缀约束。
     *
     * @param messageKey 待校验的词条键
     * @return 匹配返回 {@code true}，否则返回 {@code false}
     */
    public boolean matchesKeyPrefix(String messageKey) {
        if (!StringUtils.hasText(messageKey)) {
            return false;
        }
        if (this == UI) {
            return RESERVED_BACKEND_PREFIXES.stream().noneMatch(messageKey::startsWith);
        }
        return messageKey.startsWith(requiredPrefix);
    }

    /**
     * 严格解析词条分类字符串（忽略大小写）。
     *
     * @param raw 原始分类标识
     * @return 对应的 {@link I18nMessageCategory}
     */
    public static I18nMessageCategory parseStrict(String raw) {
        if (!StringUtils.hasText(raw)) {
            throw new BusinessException(ExtI18nResultCode.CATEGORY_PREFIX_MISMATCH, "词条分类不能为空，仅允许 UI/ERROR/MENU/DICT/ENUM");
        }
        String normalized = raw.trim().toUpperCase(Locale.ROOT);
        for (I18nMessageCategory category : values()) {
            if (category.name().equals(normalized)) {
                return category;
            }
        }
        throw new BusinessException(
                ExtI18nResultCode.CATEGORY_PREFIX_MISMATCH,
                "不支持的词条分类: " + raw + "，仅允许 UI/ERROR/MENU/DICT/ENUM"
        );
    }
}
