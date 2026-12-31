package io.github.atengk.solid.ext.portal.enums;

import lombok.Getter;
import lombok.RequiredArgsConstructor;

import java.util.Locale;

/**
 * 门户统一 6 类公开内容条目类型枚举。
 *
 * @author Ateng
 * @since 2026-12-31
 */
@Getter
@RequiredArgsConstructor
public enum PortalEntryTypeEnum {

    /**
     * 品牌自定义单页（如关于我们、联系我们、隐私政策）
     */
    PAGE("PAGE", "品牌单页", false),

    /**
     * 产品方案
     */
    PRODUCT("PRODUCT", "产品方案", true),

    /**
     * 客户案例
     */
    CASE("CASE", "客户案例", true),

    /**
     * 新闻资讯
     */
    NEWS("NEWS", "新闻资讯", true),

    /**
     * 企业公告
     */
    NOTICE("NOTICE", "企业公告", true),

    /**
     * 帮助文档（独立权限组 ext:portal:doc:* 治理）
     */
    DOC("DOC", "帮助文档", true);

    private final String code;
    private final String label;

    /**
     * 是否纳入公开 5 类全站聚合检索范围（品牌单页除外）
     */
    private final boolean searchable;

    /**
     * 按编码忽略大小写解析内容类型枚举。
     *
     * @param code 原始编码
     * @return 匹配的枚举，非法返回 {@code null}
     */
    public static PortalEntryTypeEnum fromCode(String code) {
        if (code == null || code.isBlank()) {
            return null;
        }
        String normalized = code.trim().toUpperCase(Locale.ROOT);
        for (PortalEntryTypeEnum value : values()) {
            if (value.code.equals(normalized)) {
                return value;
            }
        }
        return null;
    }

    /**
     * 判断是否归属统一内容管理权限边界（除帮助文档 DOC 外的 5 类内容）。
     *
     * @return 非帮助文档返回 {@code true}
     */
    public boolean isGeneralEntryBoundary() {
        return this != DOC;
    }
}
