package io.github.atengk.solid.ext.screen.support;

import io.github.atengk.solid.ext.screen.schema.ScreenCanvasConfig;
import io.github.atengk.solid.ext.screen.schema.ScreenSchema;
import io.github.atengk.solid.ext.screen.schema.ScreenWidgetConfig;
import io.github.atengk.solid.ext.screen.schema.ScreenWidgetData;
import io.github.atengk.solid.ext.screen.schema.ScreenWidgetVisualConfig;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 大屏 {@code 1920x1080} 24 列开箱预设模板与空白画布构造工厂。
 *
 * @author Ateng
 * @since 2026-12-12
 */
public final class ScreenPresetTemplateFactory {

    private ScreenPresetTemplateFactory() {
    }

    /**
     * 构造覆盖全部 6 类标准卡片（KPI、折线图、柱状图、饼图、仪表盘、排行榜）的 24 列开箱预设画布。
     *
     * @return 标准 {@code ScreenSchema v1} 预设模板
     */
    public static ScreenSchema buildDefaultTemplate() {
        ScreenSchema schema = new ScreenSchema();
        schema.setVersion(1);
        schema.setCanvas(buildDefaultCanvas(1920, 1080, "ateng-screen-dark", "实时业务监测驾驶舱"));

        List<ScreenWidgetConfig> widgets = new ArrayList<>(9);
        widgets.add(widget("w-kpi-total", 0, 0, 6, 4, "全站实时处理量", "kpi", "demo.realtime_kpi",
                Map.of("scope", "all"), 2, visualKpi("笔", "#38bdf8")));
        widgets.add(widget("w-kpi-core", 6, 0, 6, 4, "核心交易处理量", "kpi", "demo.realtime_kpi",
                Map.of("scope", "core"), 2, visualKpi("笔", "#22c55e")));
        widgets.add(widget("w-kpi-edge", 12, 0, 6, 4, "边缘网关接入量", "kpi", "demo.realtime_kpi",
                Map.of("scope", "edge"), 2, visualKpi("笔", "#a855f7")));
        widgets.add(widget("w-kpi-peak", 18, 0, 6, 4, "综合吞吐峰值", "kpi", "demo.realtime_kpi",
                Map.of("scope", "all"), 2, visualKpi("笔", "#f59e0b")));

        ScreenWidgetVisualConfig lineVisual = new ScreenWidgetVisualConfig();
        lineVisual.setUnit("QPS");
        lineVisual.setSmooth(Boolean.TRUE);
        lineVisual.setAreaStyle(Boolean.TRUE);
        lineVisual.setShowLegend(Boolean.TRUE);
        lineVisual.setMaxPoints(12);
        widgets.add(widget("w-trend-line", 0, 4, 12, 8, "近 15 分钟吞吐趋势", "line", "demo.traffic_trend",
                Map.of("window", "15m"), 3, lineVisual));

        ScreenWidgetVisualConfig barVisual = new ScreenWidgetVisualConfig();
        barVisual.setUnit("QPS");
        barVisual.setShowLegend(Boolean.TRUE);
        barVisual.setMaxPoints(12);
        widgets.add(widget("w-trend-bar", 12, 4, 12, 8, "近 1 小时吞吐对比", "bar", "demo.traffic_trend",
                Map.of("window", "1h"), 5, barVisual));

        ScreenWidgetVisualConfig pieVisual = new ScreenWidgetVisualConfig();
        pieVisual.setUnit("%");
        pieVisual.setShowLegend(Boolean.TRUE);
        widgets.add(widget("w-channel-pie", 0, 12, 8, 8, "入口渠道访问占比", "pie", "demo.channel_share",
                Map.of("topN", 5), 5, pieVisual));

        ScreenWidgetVisualConfig gaugeVisual = new ScreenWidgetVisualConfig();
        gaugeVisual.setUnit("%");
        gaugeVisual.setDecimals(1);
        gaugeVisual.setThresholdWarn(new BigDecimal("70"));
        gaugeVisual.setThresholdDanger(new BigDecimal("90"));
        widgets.add(widget("w-system-gauge", 8, 12, 8, 8, "集群实时负载水位", "gauge", "demo.system_load",
                Map.of(), 2, gaugeVisual));

        ScreenWidgetVisualConfig rankVisual = new ScreenWidgetVisualConfig();
        rankVisual.setUnit("%");
        rankVisual.setTopN(5);
        rankVisual.setAccentColor("#38bdf8");
        widgets.add(widget("w-channel-rank", 16, 12, 8, 8, "渠道活跃热度排行", "rank", "demo.channel_share",
                Map.of("topN", 5), 5, rankVisual));

        schema.setWidgets(widgets);
        return schema;
    }

    /**
     * 构造合法的空白 24 列画布初始化结构（用于未套用模板的新建大屏）。
     *
     * @param width     画布宽度（为空回落 1920）
     * @param height    画布高度（为空回落 1080）
     * @param themeCode 主题编码（为空回落 {@code ateng-screen-dark}）
     * @return 合法空白 {@link ScreenSchema}
     */
    public static ScreenSchema buildBlankSchema(Integer width, Integer height, String themeCode) {
        ScreenSchema schema = new ScreenSchema();
        schema.setVersion(1);
        schema.setCanvas(buildDefaultCanvas(
                width != null ? width : 1920,
                height != null ? height : 1080,
                ScreenContextSupport.trimToNull(themeCode) != null ? themeCode.trim() : "ateng-screen-dark",
                null
        ));
        schema.setWidgets(new ArrayList<>());
        return schema;
    }

    private static ScreenCanvasConfig buildDefaultCanvas(
            int width,
            int height,
            String theme,
            String subtitle
    ) {
        ScreenCanvasConfig canvas = new ScreenCanvasConfig();
        canvas.setWidth(width);
        canvas.setHeight(height);
        canvas.setColumns(24);
        canvas.setRowHeight(40);
        canvas.setGap(12);
        canvas.setScaleMode("fit");
        canvas.setTheme(theme);
        canvas.setBackgroundColor("#070b14");
        canvas.setShowHeader(Boolean.TRUE);
        canvas.setSubtitle(subtitle);
        return canvas;
    }

    private static ScreenWidgetConfig widget(
            String id,
            int x,
            int y,
            int w,
            int h,
            String title,
            String cardType,
            String metricCode,
            Map<String, Object> params,
            int refreshIntervalSec,
            ScreenWidgetVisualConfig visualConfig
    ) {
        ScreenWidgetData data = new ScreenWidgetData();
        data.setTitle(title);
        data.setCardType(cardType);
        data.setMetricCode(metricCode);
        data.setParams(new LinkedHashMap<>(params));
        data.setRefreshIntervalSec(refreshIntervalSec);
        data.setVisualConfig(visualConfig);

        ScreenWidgetConfig config = new ScreenWidgetConfig();
        config.setId(id);
        config.setX(x);
        config.setY(y);
        config.setW(w);
        config.setH(h);
        config.setMinW(4);
        config.setMinH(4);
        config.setLocked(Boolean.FALSE);
        config.setData(data);
        return config;
    }

    private static ScreenWidgetVisualConfig visualKpi(String unit, String accentColor) {
        ScreenWidgetVisualConfig visual = new ScreenWidgetVisualConfig();
        visual.setUnit(unit);
        visual.setDecimals(0);
        visual.setAccentColor(accentColor);
        visual.setShowTrend(Boolean.TRUE);
        visual.setShowSubtitle(Boolean.TRUE);
        return visual;
    }
}
