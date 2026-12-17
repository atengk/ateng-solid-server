package io.github.atengk.solid.common.spi.document;

import java.io.Serial;
import java.io.Serializable;
import java.util.List;

/**
 * PDF 视觉盖章指令配置（严格按受权印章主键定位存储对象，仅供版式可视化盖章不具法定电签效力）。
 *
 * @param sealId       视觉印章主键
 * @param positionMode 定位模式（坐标、关键字或跨页骑缝）
 * @param pageNo       坐标盖章目标页码（1-based）
 * @param x            坐标横轴位置（磅）
 * @param y            坐标纵轴位置（磅）
 * @param widthPt      印章渲染宽度（磅，空则取印章默认尺寸）
 * @param heightPt     印章渲染高度（磅，空则取印章默认尺寸）
 * @param keyword      关键字定位文本
 * @param ignoreCase   关键字匹配是否忽略大小写
 * @param matchMode    关键字命中策略（首个、末个或全部）
 * @param offsetX      关键字相对横向偏移量（磅）
 * @param offsetY      关键字相对纵向偏移量（磅）
 * @param targetPages  指定盖章或骑缝章作用页码列表（1-based）
 * @author Ateng
 * @since 2026-12-17
 */
public record DocumentSealSpec(
        Long sealId,
        DocumentSealPositionMode positionMode,
        Integer pageNo,
        Float x,
        Float y,
        Float widthPt,
        Float heightPt,
        String keyword,
        Boolean ignoreCase,
        DocumentSealMatchMode matchMode,
        Float offsetX,
        Float offsetY,
        List<Integer> targetPages
) implements Serializable {

    @Serial
    private static final long serialVersionUID = 1L;
}
