package io.github.atengk.solid.common.spi.screen;

import java.io.Serial;
import java.io.Serializable;

/**
 * 大屏指标采样与业务主动推流统一外层信封载荷。
 *
 * @param metricCode 指标编码
 * @param dataShape  规范数据形态
 * @param data       对应形态的数据载荷对象
 * @param sampledAt  采样时间戳字符串（ISO-8601 或标准格式）
 * @author Ateng
 * @since 2026-12-12
 */
public record ScreenMetricPayload(
        String metricCode,
        MetricDataShape dataShape,
        Object data,
        String sampledAt
) implements Serializable {

    @Serial
    private static final long serialVersionUID = 1L;
}
