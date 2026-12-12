package io.github.atengk.solid.ext.screen.vo;

import io.github.atengk.solid.common.spi.screen.MetricDataShape;
import lombok.AllArgsConstructor;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.io.Serial;
import java.io.Serializable;

/**
 * 单张大屏卡片采样与预览统一指标结果视图（同时用于预览、首帧快照与 WS 下行帧项目）。
 *
 * @author Ateng
 * @since 2026-12-12
 */
@Data
@NoArgsConstructor
@AllArgsConstructor
public class ScreenWidgetMetricResultVO implements Serializable {

    @Serial
    private static final long serialVersionUID = 1L;

    /**
     * 关联卡片标识
     */
    private String widgetKey;

    /**
     * 指标编码
     */
    private String metricCode;

    /**
     * 规范数据形态
     */
    private MetricDataShape dataShape;

    /**
     * 规范数据载荷对象
     */
    private Object data;

    /**
     * 采样时间戳（ISO-8601）
     */
    private String sampledAt;

    /**
     * 单卡降级错误摘要（正常采样时为 null）
     */
    private String errorMsg;
}
