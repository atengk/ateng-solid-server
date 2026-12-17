package io.github.atengk.solid.common.spi.document;

/**
 * 视觉印章定位模式（不实现 {@code IBaseEnum} 以避免暴露至内核枚举接口）。
 *
 * @author Ateng
 * @since 2026-12-17
 */
public enum DocumentSealPositionMode {

    /**
     * 按页码与坐标精确盖章
     */
    COORDINATE,

    /**
     * 按文档正文关键字锚点自动定位盖章
     */
    KEYWORD,

    /**
     * 跨多页边缘切分压印骑缝章
     */
    CROSS_PAGE
}
