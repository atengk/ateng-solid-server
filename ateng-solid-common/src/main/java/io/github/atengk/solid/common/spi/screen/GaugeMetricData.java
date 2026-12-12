package io.github.atengk.solid.common.spi.screen;

import java.io.Serial;
import java.io.Serializable;
import java.math.BigDecimal;

/**
 * 仪表盘进度指标规范载荷（服务 {@link ScreenCardType#GAUGE} 卡片）。
 *
 * @param value 当前值
 * @param min   仪表盘刻度下限
 * @param max   仪表盘刻度上限
 * @param unit  数值单位
 * @author Ateng
 * @since 2026-12-12
 */
public record GaugeMetricData(
        BigDecimal value,
        BigDecimal min,
        BigDecimal max,
        String unit
) implements Serializable {

    @Serial
    private static final long serialVersionUID = 1L;
}
