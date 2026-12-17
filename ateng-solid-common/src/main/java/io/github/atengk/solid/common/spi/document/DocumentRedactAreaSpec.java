package io.github.atengk.solid.common.spi.document;

import java.io.Serial;
import java.io.Serializable;

/**
 * PDF 物理涂黑矩形区域定义。
 *
 * @param pageNo 目标页码（1-based）
 * @param x      矩形左下角横坐标（磅）
 * @param y      矩形左下角纵坐标（磅）
 * @param width  涂黑区域宽度（磅）
 * @param height 涂黑区域高度（磅）
 * @author Ateng
 * @since 2026-12-17
 */
public record DocumentRedactAreaSpec(
        Integer pageNo,
        Float x,
        Float y,
        Float width,
        Float height
) implements Serializable {

    @Serial
    private static final long serialVersionUID = 1L;
}
