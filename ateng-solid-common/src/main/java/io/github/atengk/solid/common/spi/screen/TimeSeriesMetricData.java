package io.github.atengk.solid.common.spi.screen;

import java.io.Serial;
import java.io.Serializable;
import java.math.BigDecimal;
import java.util.List;

/**
 * 时序折线与柱状图规范载荷（服务 {@link ScreenCardType#LINE} / {@link ScreenCardType#BAR} 卡片）。
 *
 * @param categories 时间或维度横轴刻度列表
 * @param series     多数据序列集合
 * @param unit       数值统一单位
 * @author Ateng
 * @since 2026-12-12
 */
public record TimeSeriesMetricData(
        List<String> categories,
        List<SeriesItem> series,
        String unit
) implements Serializable {

    @Serial
    private static final long serialVersionUID = 1L;

    public TimeSeriesMetricData {
        categories = categories == null ? List.of() : List.copyOf(categories);
        series = series == null ? List.of() : List.copyOf(series);
    }

    /**
     * 时序数据单条序列定义。
     *
     * @param name   序列名称
     * @param values 与横轴刻度对齐的数值序列
     * @author Ateng
     * @since 2026-12-12
     */
    public record SeriesItem(
            String name,
            List<BigDecimal> values
    ) implements Serializable {

        @Serial
        private static final long serialVersionUID = 1L;

        public SeriesItem {
            values = values == null ? List.of() : List.copyOf(values);
        }
    }
}
