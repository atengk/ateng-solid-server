package io.github.atengk.solid.common.spi.screen;

import java.io.Serial;
import java.io.Serializable;
import java.math.BigDecimal;

/**
 * KPI 数字指标规范载荷（服务 {@link ScreenCardType#KPI} 卡片）。
 *
 * @param value    主数值
 * @param unit     单位文本
 * @param trend    趋势方向（如 up / down / flat）
 * @param delta    较上期变化值或幅度
 * @param target   目标参考值
 * @param subtitle 辅助副标题说明
 * @author Ateng
 * @since 2026-12-12
 */
public record KpiMetricData(
        BigDecimal value,
        String unit,
        String trend,
        BigDecimal delta,
        BigDecimal target,
        String subtitle
) implements Serializable {

    @Serial
    private static final long serialVersionUID = 1L;
}
