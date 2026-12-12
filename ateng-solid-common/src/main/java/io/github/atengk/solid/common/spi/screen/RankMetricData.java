package io.github.atengk.solid.common.spi.screen;

import java.io.Serial;
import java.io.Serializable;
import java.math.BigDecimal;
import java.util.List;

/**
 * 排行榜指标规范载荷（服务 {@link ScreenCardType#RANK} 卡片）。
 *
 * @param items 有序排行条目集合
 * @param unit  默认数值单位
 * @author Ateng
 * @since 2026-12-12
 */
public record RankMetricData(
        List<RankItem> items,
        String unit
) implements Serializable {

    @Serial
    private static final long serialVersionUID = 1L;

    public RankMetricData {
        items = items == null ? List.of() : List.copyOf(items);
    }

    /**
     * 排行榜单条明细定义。
     *
     * @param label 维度名称
     * @param value 排序数值
     * @param unit  条目标注单位
     * @param extra 补充说明文本
     * @author Ateng
     * @since 2026-12-12
     */
    public record RankItem(
            String label,
            BigDecimal value,
            String unit,
            String extra
    ) implements Serializable {

        @Serial
        private static final long serialVersionUID = 1L;
    }
}
