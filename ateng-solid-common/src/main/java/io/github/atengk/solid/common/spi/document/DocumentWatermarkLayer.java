package io.github.atengk.solid.common.spi.document;

/**
 * PDF 水印叠加层级（不实现 {@code IBaseEnum} 以避免暴露至内核枚举接口）。
 *
 * @author Ateng
 * @since 2026-12-17
 */
public enum DocumentWatermarkLayer {

    /**
     * 置于页面内容上方（防遮挡可读半透明覆盖层）
     */
    OVERLAY,

    /**
     * 置于页面内容下方（底层衬底水印）
     */
    UNDERLAY
}
