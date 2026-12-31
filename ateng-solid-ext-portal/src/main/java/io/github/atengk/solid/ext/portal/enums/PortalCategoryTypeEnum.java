package io.github.atengk.solid.ext.portal.enums;

import lombok.Getter;
import lombok.RequiredArgsConstructor;

import java.util.Locale;

/**
 * 门户内容分类与多级文档目录树归属域枚举。
 *
 * @author Ateng
 * @since 2026-12-31
 */
@Getter
@RequiredArgsConstructor
public enum PortalCategoryTypeEnum {

    /**
     * 产品方案分类
     */
    PRODUCT("PRODUCT", "产品方案分类", false),

    /**
     * 客户案例分类
     */
    CASE("CASE", "客户案例分类", false),

    /**
     * 新闻资讯分类
     */
    NEWS("NEWS", "新闻资讯分类", false),

    /**
     * 企业公告分类
     */
    NOTICE("NOTICE", "企业公告分类", false),

    /**
     * 帮助文档多级目录树
     */
    DOC("DOC", "帮助文档目录", true),

    /**
     * 公开资料下载分类
     */
    DOWNLOAD("DOWNLOAD", "资料下载分类", false);

    private final String code;
    private final String label;

    /**
     * 是否支持多级目录树嵌套（仅 DOC 支持多级，其余仅限单级）
     */
    private final boolean multiLevelSupported;

    /**
     * 按编码忽略大小写解析分类域枚举。
     *
     * @param code 原始编码
     * @return 匹配的枚举，非法返回 {@code null}
     */
    public static PortalCategoryTypeEnum fromCode(String code) {
        if (code == null || code.isBlank()) {
            return null;
        }
        String normalized = code.trim().toUpperCase(Locale.ROOT);
        for (PortalCategoryTypeEnum value : values()) {
            if (value.code.equals(normalized)) {
                return value;
            }
        }
        return null;
    }
}
