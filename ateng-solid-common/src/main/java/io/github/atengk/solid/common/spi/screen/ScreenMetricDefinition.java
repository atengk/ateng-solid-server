package io.github.atengk.solid.common.spi.screen;

import java.io.Serial;
import java.io.Serializable;
import java.util.List;
import java.util.Set;

/**
 * 大屏白名单指标元数据定义，由 {@link SolidMetricDataProvider} 静态注册声明。
 *
 * @param metricCode         全局唯一指标编码
 * @param name               指标展示名称
 * @param group              所属分组名称
 * @param description        指标业务说明
 * @param dataShape          规范输出数据结构形态
 * @param supportedCardTypes 允许绑定的大屏卡片视觉形态集合
 * @param minIntervalSeconds 允许配置的最小采样周期秒数（强制 {@code >= 1}）
 * @param params             白名单可接受参数定义集合
 * @author Ateng
 * @since 2026-12-12
 */
public record ScreenMetricDefinition(
        String metricCode,
        String name,
        String group,
        String description,
        MetricDataShape dataShape,
        Set<ScreenCardType> supportedCardTypes,
        int minIntervalSeconds,
        List<MetricParamDefinition> params
) implements Serializable {

    @Serial
    private static final long serialVersionUID = 1L;

    public ScreenMetricDefinition {
        if (minIntervalSeconds < 1) {
            throw new IllegalArgumentException("minIntervalSeconds 必须大于等于 1");
        }
        supportedCardTypes = supportedCardTypes == null ? Set.of() : Set.copyOf(supportedCardTypes);
        params = params == null ? List.of() : List.copyOf(params);
    }
}
