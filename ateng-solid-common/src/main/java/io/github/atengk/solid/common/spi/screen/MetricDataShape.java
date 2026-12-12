package io.github.atengk.solid.common.spi.screen;

/**
 * 指标数据规范结构形态枚举（5 种，映射 6 类标准大屏卡片）。
 *
 * @author Ateng
 * @since 2026-12-12
 */
public enum MetricDataShape {

    /** 单值指标形态（对应 KPI 卡片） */
    KPI,

    /** 多序列时序形态（对应 LINE / BAR 卡片） */
    TIME_SERIES,

    /** 分类占比形态（对应 PIE / BAR / RANK 兼容卡片） */
    CATEGORY_PROPORTION,

    /** 区间仪表盘形态（对应 GAUGE 卡片） */
    GAUGE,

    /** 排行榜有序列表形态（对应 RANK 卡片） */
    RANK
}
