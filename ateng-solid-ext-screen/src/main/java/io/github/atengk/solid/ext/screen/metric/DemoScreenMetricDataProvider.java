package io.github.atengk.solid.ext.screen.metric;

import io.github.atengk.boot.core.exception.BusinessException;
import io.github.atengk.solid.common.spi.screen.CategoryProportionMetricData;
import io.github.atengk.solid.common.spi.screen.GaugeMetricData;
import io.github.atengk.solid.common.spi.screen.KpiMetricData;
import io.github.atengk.solid.common.spi.screen.MetricDataShape;
import io.github.atengk.solid.common.spi.screen.MetricParamDefinition;
import io.github.atengk.solid.common.spi.screen.MetricParamType;
import io.github.atengk.solid.common.spi.screen.ScreenCardType;
import io.github.atengk.solid.common.spi.screen.ScreenMetricDefinition;
import io.github.atengk.solid.common.spi.screen.ScreenMetricPayload;
import io.github.atengk.solid.common.spi.screen.SolidMetricDataProvider;
import io.github.atengk.solid.common.spi.screen.TimeSeriesMetricData;
import io.github.atengk.solid.ext.screen.enums.ExtScreenResultCode;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * 实时数据大屏内置 4 项零副作用演示指标提供者（仅在 {@code demo-metrics-enabled=true} 时装配）。
 *
 * @author Ateng
 * @since 2026-12-12
 */
public class DemoScreenMetricDataProvider implements SolidMetricDataProvider {

    public static final String METRIC_REALTIME_KPI = "demo.realtime_kpi";
    public static final String METRIC_TRAFFIC_TREND = "demo.traffic_trend";
    public static final String METRIC_CHANNEL_SHARE = "demo.channel_share";
    public static final String METRIC_SYSTEM_LOAD = "demo.system_load";

    private static final DateTimeFormatter LABEL_TIME_FMT =
            DateTimeFormatter.ofPattern("HH:mm:ss").withZone(ZoneId.systemDefault());

    private final Clock clock;
    private final List<ScreenMetricDefinition> definitions;

    /**
     * 使用指定时钟构造零副作用演示指标提供者。
     *
     * @param clock 时钟实例
     */
    public DemoScreenMetricDataProvider(Clock clock) {
        this.clock = clock != null ? clock : Clock.systemDefaultZone();
        this.definitions = List.of(
                new ScreenMetricDefinition(
                        METRIC_REALTIME_KPI,
                        "实时业务处理量",
                        "演示指标",
                        "统计指定口径下的实时交易与请求累计处理量及环比表现（演示数据，无持久化副作用）",
                        MetricDataShape.KPI,
                        Set.of(ScreenCardType.KPI),
                        1,
                        List.of(new MetricParamDefinition(
                                "scope",
                                "统计口径",
                                MetricParamType.ENUM,
                                false,
                                "all",
                                List.of("all", "core", "edge"),
                                "汇总口径（all 全部 / core 核心 / edge 边缘）"
                        ))
                ),
                new ScreenMetricDefinition(
                        METRIC_TRAFFIC_TREND,
                        "实时吞吐趋势",
                        "演示指标",
                        "近一段滑动时间窗口的总请求与成功处理双序列趋势（演示数据，无持久化副作用）",
                        MetricDataShape.TIME_SERIES,
                        Set.of(ScreenCardType.LINE, ScreenCardType.BAR),
                        1,
                        List.of(new MetricParamDefinition(
                                "window",
                                "时间窗口",
                                MetricParamType.ENUM,
                                false,
                                "15m",
                                List.of("15m", "1h"),
                                "统计时间窗口"
                        ))
                ),
                new ScreenMetricDefinition(
                        METRIC_CHANNEL_SHARE,
                        "渠道占比与排行",
                        "演示指标",
                        "各终端渠道访问构成占比，兼顾饼图、柱状图与排行榜形态（演示数据，无持久化副作用）",
                        MetricDataShape.CATEGORY_PROPORTION,
                        Set.of(ScreenCardType.PIE, ScreenCardType.BAR, ScreenCardType.RANK),
                        1,
                        List.of(new MetricParamDefinition(
                                "topN",
                                "展示条数",
                                MetricParamType.INTEGER,
                                false,
                                5,
                                List.of(),
                                "最多返回的前列渠道数目（1 ~ 10）"
                        ))
                ),
                new ScreenMetricDefinition(
                        METRIC_SYSTEM_LOAD,
                        "节点实时负载",
                        "演示指标",
                        "计算集群实时综合负载水位百分比（演示数据，无持久化副作用）",
                        MetricDataShape.GAUGE,
                        Set.of(ScreenCardType.GAUGE),
                        1,
                        List.of()
                )
        );
    }

    @Override
    public List<ScreenMetricDefinition> getDefinitions() {
        return definitions;
    }

    @Override
    public ScreenMetricPayload query(Long tenantId, String metricCode, Map<String, Object> params) {
        Instant now = clock.instant();
        String sampledAt = DateTimeFormatter.ISO_INSTANT.format(now);
        long epochSec = now.getEpochSecond();
        Map<String, Object> safeParams = params == null ? Map.of() : params;

        return switch (metricCode) {
            case METRIC_REALTIME_KPI -> new ScreenMetricPayload(
                    METRIC_REALTIME_KPI,
                    MetricDataShape.KPI,
                    buildRealtimeKpi(epochSec, safeParams),
                    sampledAt
            );
            case METRIC_TRAFFIC_TREND -> new ScreenMetricPayload(
                    METRIC_TRAFFIC_TREND,
                    MetricDataShape.TIME_SERIES,
                    buildTrafficTrend(now, safeParams),
                    sampledAt
            );
            case METRIC_CHANNEL_SHARE -> new ScreenMetricPayload(
                    METRIC_CHANNEL_SHARE,
                    MetricDataShape.CATEGORY_PROPORTION,
                    buildChannelShare(epochSec, safeParams),
                    sampledAt
            );
            case METRIC_SYSTEM_LOAD -> new ScreenMetricPayload(
                    METRIC_SYSTEM_LOAD,
                    MetricDataShape.GAUGE,
                    buildSystemLoad(epochSec),
                    sampledAt
            );
            default -> throw new BusinessException(
                    ExtScreenResultCode.SCREEN_METRIC_NOT_ALLOWED,
                    "未知演示指标编码: " + metricCode
            );
        };
    }

    private static KpiMetricData buildRealtimeKpi(long epochSec, Map<String, Object> params) {
        String scope = String.valueOf(params.getOrDefault("scope", "all"));
        long base = switch (scope) {
            case "core" -> 96000L;
            case "edge" -> 32000L;
            default -> 128000L;
        };
        long offset = (epochSec % 600) * 19L + Math.round(Math.sin(epochSec / 6.0) * 120.0);
        BigDecimal value = BigDecimal.valueOf(base + Math.max(0L, offset));
        BigDecimal target = BigDecimal.valueOf(base + 15000L);
        BigDecimal delta = BigDecimal.valueOf(6.8 + ((epochSec % 10) * 0.25))
                .setScale(1, RoundingMode.HALF_UP);
        String subtitle = switch (scope) {
            case "core" -> "核心交易域口径";
            case "edge" -> "边缘网关接入域口径";
            default -> "全站实时汇总口径";
        };
        return new KpiMetricData(value, "笔", "up", delta, target, subtitle);
    }

    private static TimeSeriesMetricData buildTrafficTrend(Instant now, Map<String, Object> params) {
        String window = String.valueOf(params.getOrDefault("window", "15m"));
        int points = "1h".equals(window) ? 12 : 8;
        long stepSeconds = "1h".equals(window) ? 300L : 120L;

        List<String> categories = new ArrayList<>(points);
        List<BigDecimal> totalValues = new ArrayList<>(points);
        List<BigDecimal> successValues = new ArrayList<>(points);

        for (int i = points - 1; i >= 0; i--) {
            Instant bucketTime = now.minusSeconds(i * stepSeconds);
            long tick = bucketTime.getEpochSecond() / Math.max(1L, stepSeconds / 10L);
            double wave = Math.sin(tick * 0.65) * 180.0 + Math.cos(tick * 0.35) * 90.0;
            BigDecimal total = BigDecimal.valueOf(1450.0 + wave).setScale(0, RoundingMode.HALF_UP);
            BigDecimal success = total.multiply(BigDecimal.valueOf(0.986)).setScale(0, RoundingMode.HALF_UP);
            categories.add(LABEL_TIME_FMT.format(bucketTime));
            totalValues.add(total);
            successValues.add(success);
        }

        return new TimeSeriesMetricData(
                categories,
                List.of(
                        new TimeSeriesMetricData.SeriesItem("总请求", totalValues),
                        new TimeSeriesMetricData.SeriesItem("成功响应", successValues)
                ),
                "QPS"
        );
    }

    private static CategoryProportionMetricData buildChannelShare(long epochSec, Map<String, Object> params) {
        int topN = 5;
        Object rawTopN = params.get("topN");
        if (rawTopN instanceof Number num) {
            topN = Math.max(1, Math.min(10, num.intValue()));
        }
        double jitter = (epochSec % 7) * 0.3;
        List<CategoryProportionMetricData.ProportionItem> all = List.of(
                new CategoryProportionMetricData.ProportionItem("Web 管理台", BigDecimal.valueOf(42.5 + jitter)),
                new CategoryProportionMetricData.ProportionItem("OpenAPI 网关", BigDecimal.valueOf(26.8)),
                new CategoryProportionMetricData.ProportionItem("移动端 H5", BigDecimal.valueOf(15.4)),
                new CategoryProportionMetricData.ProportionItem("小程序矩阵", BigDecimal.valueOf(9.7)),
                new CategoryProportionMetricData.ProportionItem("桌面客户端", BigDecimal.valueOf(5.6 - jitter))
        );
        List<CategoryProportionMetricData.ProportionItem> limited = all.subList(0, Math.min(topN, all.size()));
        return new CategoryProportionMetricData(limited, "%");
    }

    private static GaugeMetricData buildSystemLoad(long epochSec) {
        double load = 64.0 + Math.sin(epochSec / 8.0) * 14.5;
        BigDecimal value = BigDecimal.valueOf(Math.max(5.0, Math.min(98.0, load)))
                .setScale(1, RoundingMode.HALF_UP);
        return new GaugeMetricData(value, BigDecimal.ZERO, new BigDecimal("100"), "%");
    }
}
