package io.github.atengk.solid.common.spi.screen;

/**
 * 大屏标准卡片视觉形态枚举（6 类）。
 *
 * @author Ateng
 * @since 2026-12-12
 */
public enum ScreenCardType {

    /** 关键指标数字卡 */
    KPI,

    /** 折线趋势图 */
    LINE,

    /** 柱状对比图 */
    BAR,

    /** 占比饼图/环形图 */
    PIE,

    /** 仪表盘进度图 */
    GAUGE,

    /** 排行榜列表图 */
    RANK
}
