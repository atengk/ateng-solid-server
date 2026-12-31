package io.github.atengk.solid.ext.portal.enums;

import lombok.Getter;
import lombok.RequiredArgsConstructor;

import java.util.Locale;

/**
 * 门户首页 10 类受控白名单结构化区块类型枚举。
 *
 * @author Ateng
 * @since 2026-12-31
 */
@Getter
@RequiredArgsConstructor
public enum PortalBlockTypeEnum {

    /**
     * 首屏主视觉横幅
     */
    HERO("hero", "首屏主视觉"),

    /**
     * 核心数字指标条
     */
    STATS("stats", "核心数字指标"),

    /**
     * 核心能力特性网格
     */
    FEATURES("features", "核心能力特性"),

    /**
     * 精选产品方案橱窗（服务端内嵌摘要卡片）
     */
    PRODUCTS_SHOWCASE("products_showcase", "产品方案橱窗"),

    /**
     * 精选客户案例橱窗（服务端内嵌摘要卡片）
     */
    CASES_SHOWCASE("cases_showcase", "客户案例橱窗"),

    /**
     * 客户与生态品牌 Logo 墙
     */
    LOGO_WALL("logo_wall", "客户 Logo 墙"),

    /**
     * 客户评价与证言卡片
     */
    TESTIMONIALS("testimonials", "客户证言"),

    /**
     * 最新动态与公告橱窗（服务端内嵌摘要卡片）
     */
    NEWS_SHOWCASE("news_showcase", "新闻动态橱窗"),

    /**
     * 常见问题手风琴
     */
    FAQ("faq", "常见问题"),

    /**
     * 底部转化行动横幅
     */
    CTA_BANNER("cta_banner", "行动转化横幅");

    private final String code;
    private final String label;

    /**
     * 按类型编码忽略大小写解析区块类型枚举。
     *
     * @param code 原始区块类型编码
     * @return 匹配的枚举，不在白名单返回 {@code null}
     */
    public static PortalBlockTypeEnum fromCode(String code) {
        if (code == null || code.isBlank()) {
            return null;
        }
        String normalized = code.trim().toLowerCase(Locale.ROOT);
        for (PortalBlockTypeEnum value : values()) {
            if (value.code.equals(normalized)) {
                return value;
            }
        }
        return null;
    }

    /**
     * 判断当前区块是否需要服务端在 {@code /portal/home} 内嵌精选内容卡片。
     *
     * @return 为橱窗类区块返回 {@code true}
     */
    public boolean isShowcaseBlock() {
        return this == PRODUCTS_SHOWCASE || this == CASES_SHOWCASE || this == NEWS_SHOWCASE;
    }
}
