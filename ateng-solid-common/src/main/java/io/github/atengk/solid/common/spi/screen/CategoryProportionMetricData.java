package io.github.atengk.solid.common.spi.screen;

import java.io.Serial;
import java.io.Serializable;
import java.math.BigDecimal;
import java.util.List;

/**
 * 分类占比规范载荷（服务 {@link ScreenCardType#PIE} / {@link ScreenCardType#BAR} 及兼容适配 {@link ScreenCardType#RANK} 卡片）。
 *
 * @param items 分类占比明细集合
 * @param unit  数值单位
 * @author Ateng
 * @since 2026-12-12
 */
public record CategoryProportionMetricData(
        List<ProportionItem> items,
        String unit
) implements Serializable {

    @Serial
    private static final long serialVersionUID = 1L;

    public CategoryProportionMetricData {
        items = items == null ? List.of() : List.copyOf(items);
    }

    /**
     * 单个分类占比项定义。
     *
     * @param name  分类名称
     * @param value 分类数值
     * @author Ateng
     * @since 2026-12-12
     */
    public record ProportionItem(
            String name,
            BigDecimal value
    ) implements Serializable {

        @Serial
        private static final long serialVersionUID = 1L;
    }
}
