package io.github.atengk.solid.common.spi.screen;

import io.github.atengk.solid.common.autoconfigure.ScreenCommonAutoConfiguration;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;

import java.io.ByteArrayOutputStream;
import java.io.ObjectOutputStream;
import java.io.Serializable;
import java.math.BigDecimal;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * {@code ateng-solid-common} 实时大屏 SPI 契约与默认 {@code Noop} 降级装配单元测试。
 *
 * @author Ateng
 * @since 2026-12-12
 */
class ScreenCommonSpiTest {

    private final ApplicationContextRunner contextRunner = new ApplicationContextRunner()
            .withConfiguration(AutoConfigurations.of(ScreenCommonAutoConfiguration.class));

    @Test
    @DisplayName("ScreenMetricDefinition 与各规范数据载体应当校验最小间隔、锁定集合并支持序列化")
    void shouldValidateMetricDefinitionConstraintsAndSerializePayloads() throws Exception {
        Set<ScreenCardType> cardTypes = new HashSet<>();
        cardTypes.add(ScreenCardType.KPI);
        MetricParamDefinition paramDef = new MetricParamDefinition(
                "window", "统计窗口", MetricParamType.ENUM, true, "15m", List.of("15m", "1h"), "窗口范围"
        );
        ScreenMetricDefinition definition = new ScreenMetricDefinition(
                "demo.kpi", "实时总量", "核心指标", "演示 KPI 指标",
                MetricDataShape.KPI, cardTypes, 2, List.of(paramDef)
        );
        cardTypes.add(ScreenCardType.LINE);

        assertThat(definition.supportedCardTypes()).containsExactly(ScreenCardType.KPI);
        assertThatThrownBy(() -> definition.supportedCardTypes().add(ScreenCardType.BAR))
                .isInstanceOf(UnsupportedOperationException.class);
        assertThatThrownBy(() -> definition.params().add(paramDef))
                .isInstanceOf(UnsupportedOperationException.class);
        assertThatThrownBy(() -> paramDef.enumValues().add("24h"))
                .isInstanceOf(UnsupportedOperationException.class);

        assertThatThrownBy(() -> new ScreenMetricDefinition(
                "bad.metric", "非法间隔", "核心", "间隔小于 1 秒",
                MetricDataShape.KPI, Set.of(ScreenCardType.KPI), 0, List.of()
        )).isInstanceOf(IllegalArgumentException.class);

        KpiMetricData kpi = new KpiMetricData(BigDecimal.valueOf(1280), "次", "up", BigDecimal.TEN, BigDecimal.valueOf(2000), "今日累计");
        TimeSeriesMetricData ts = new TimeSeriesMetricData(
                List.of("10:00", "10:05"),
                List.of(new TimeSeriesMetricData.SeriesItem("QPS", List.of(BigDecimal.ONE, BigDecimal.TEN))),
                "req/s"
        );
        CategoryProportionMetricData prop = new CategoryProportionMetricData(
                List.of(new CategoryProportionMetricData.ProportionItem("Web", BigDecimal.valueOf(60))),
                "%"
        );
        GaugeMetricData gauge = new GaugeMetricData(BigDecimal.valueOf(68.5), BigDecimal.ZERO, BigDecimal.valueOf(100), "%");
        RankMetricData rank = new RankMetricData(
                List.of(new RankMetricData.RankItem("华东节点", BigDecimal.valueOf(500), "单", "TOP1")),
                "单"
        );
        ScreenMetricPayload payload = new ScreenMetricPayload("demo.kpi", MetricDataShape.KPI, kpi, "2026-12-12T17:00:00Z");

        for (Serializable item : List.of(definition, paramDef, kpi, ts, prop, gauge, rank, payload)) {
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            try (ObjectOutputStream oos = new ObjectOutputStream(out)) {
                oos.writeObject(item);
            }
            assertThat(out.toByteArray()).isNotEmpty();
        }
    }

    @Test
    @DisplayName("未注册自定义实现时默认装配 NoopScreenMetricPublisher，存在实现时自动让位")
    void shouldProvideNoopPublisherByDefaultAndYieldToCustomImplementation() {
        contextRunner.run(context -> {
            assertThat(context).hasSingleBean(ScreenMetricPublisher.class);
            ScreenMetricPublisher publisher = context.getBean(ScreenMetricPublisher.class);
            assertThat(publisher).isInstanceOf(NoopScreenMetricPublisher.class);
            assertThatCode(() -> publisher.publish(0L, "demo.kpi", Map.of(), new KpiMetricData(
                    BigDecimal.ONE, "次", "flat", BigDecimal.ZERO, BigDecimal.TEN, "demo"
            ))).doesNotThrowAnyException();
            assertThatCode(() -> publisher.publish(0L, "demo.kpi", null, new ScreenMetricPayload(
                    "demo.kpi", MetricDataShape.KPI, Map.of(), "2026-12-12T17:00:00Z"
            ))).doesNotThrowAnyException();
        });

        contextRunner
                .withBean("customScreenMetricPublisher", ScreenMetricPublisher.class, () -> new ScreenMetricPublisher() {
                    @Override
                    public void publish(Long tenantId, String metricCode, Map<String, Object> params, Object data) {
                    }

                    @Override
                    public void publish(Long tenantId, String metricCode, Map<String, Object> params, ScreenMetricPayload payload) {
                    }
                })
                .run(context -> {
                    assertThat(context).hasSingleBean(ScreenMetricPublisher.class);
                    assertThat(context.getBean(ScreenMetricPublisher.class))
                            .isNotInstanceOf(NoopScreenMetricPublisher.class);
                });
    }
}
