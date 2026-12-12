package io.github.atengk.solid.ext.screen;

import io.github.atengk.boot.core.exception.BusinessException;
import io.github.atengk.solid.common.spi.screen.KpiMetricData;
import io.github.atengk.solid.common.spi.screen.MetricDataShape;
import io.github.atengk.solid.common.spi.screen.ScreenCardType;
import io.github.atengk.solid.common.spi.screen.ScreenMetricDefinition;
import io.github.atengk.solid.common.spi.screen.ScreenMetricPayload;
import io.github.atengk.solid.common.spi.screen.SolidMetricDataProvider;
import io.github.atengk.solid.ext.screen.enums.ExtScreenResultCode;
import io.github.atengk.solid.ext.screen.env.ExtScreenEnvironmentPostProcessor;
import io.github.atengk.solid.ext.screen.metric.DemoScreenMetricDataProvider;
import io.github.atengk.solid.ext.screen.properties.SolidExtScreenProperties;
import io.github.atengk.solid.ext.screen.request.ScreenMetricPreviewRequest;
import io.github.atengk.solid.ext.screen.schema.ScreenSchema;
import io.github.atengk.solid.ext.screen.schema.ScreenWidgetConfig;
import io.github.atengk.solid.ext.screen.service.ScreenMetricQueryService;
import io.github.atengk.solid.ext.screen.support.ScreenMetricRegistry;
import io.github.atengk.solid.ext.screen.support.ScreenPresetTemplateFactory;
import io.github.atengk.solid.ext.screen.support.ScreenSchemaValidator;
import io.github.atengk.solid.ext.screen.vo.ScreenWidgetMetricResultVO;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.mock.env.MockEnvironment;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * {@code ext-screen} 前置环境四态联动、白名单指标重复码 Fail-Fast、{@code ScreenSchemaValidator} 安全校验与
 * {@code 3s} 超时隔离单元测试。
 *
 * @author Ateng
 * @since 2026-12-12
 */
class ScreenSchemaValidatorAndRegistryTest {

    private static final Clock FIXED_CLOCK =
            Clock.fixed(Instant.parse("2026-12-12T08:00:00Z"), ZoneOffset.UTC);

    @Test
    @DisplayName("ExtScreenEnvironmentPostProcessor 应当正确推导全关/单开/双开四态并仅在 WS 开启时兜底端点与 512KB 基线")
    void shouldDeriveSharedRealtimeBooleansAndWsDefaultsAcrossFourStates() {
        ExtScreenEnvironmentPostProcessor processor = new ExtScreenEnvironmentPostProcessor();

        MockEnvironment allOff = new MockEnvironment()
                .withProperty("ateng.solid.ext.notice.enabled", "false")
                .withProperty("ateng.solid.ext.screen.enabled", "false");
        processor.postProcessEnvironment(allOff, null);
        assertThat(allOff.getProperty("ateng.boot.realtime.enabled", Boolean.class)).isFalse();
        assertThat(allOff.getProperty("ateng.boot.realtime.sse.enabled", Boolean.class)).isFalse();
        assertThat(allOff.getProperty("ateng.boot.realtime.websocket.enabled", Boolean.class)).isFalse();
        assertThat(allOff.getProperty("ateng.boot.realtime.websocket.overflow-policy")).isNull();

        MockEnvironment screenOnly = new MockEnvironment()
                .withProperty("ateng.solid.ext.notice.enabled", "false")
                .withProperty("ateng.solid.ext.screen.enabled", "true")
                .withProperty("ateng.solid.ext.screen.realtime-enabled", "true");
        processor.postProcessEnvironment(screenOnly, null);
        assertThat(screenOnly.getProperty("ateng.boot.realtime.enabled", Boolean.class)).isTrue();
        assertThat(screenOnly.getProperty("ateng.boot.realtime.sse.enabled", Boolean.class)).isFalse();
        assertThat(screenOnly.getProperty("ateng.boot.realtime.websocket.enabled", Boolean.class)).isTrue();
        assertThat(screenOnly.getProperty("ateng.boot.realtime.websocket.max-text-message-buffer-size"))
                .isEqualTo("512KB");
        assertThat(screenOnly.getProperty("ateng.boot.realtime.websocket.overflow-policy"))
                .isEqualTo("DROP_OLDEST_DROPPABLE");
        assertThat(screenOnly.getProperty("ateng.boot.realtime.websocket.endpoints.default.path"))
                .isEqualTo("/admin/ext/screen/ws");
        assertThat(screenOnly.getProperty("ateng.boot.realtime.websocket.endpoints.screen-public.path"))
                .isEqualTo("/public/ext/screen/ws");
    }

    @Test
    @DisplayName("存在重复 metricCode 的指标提供者应当启动期立即 Fail-Fast 抛出 IllegalStateException")
    void shouldFailFastOnDuplicateMetricCode() {
        DemoScreenMetricDataProvider p1 = new DemoScreenMetricDataProvider(FIXED_CLOCK);
        SolidMetricDataProvider duplicateProvider = new SolidMetricDataProvider() {
            @Override
            public List<ScreenMetricDefinition> getDefinitions() {
                return List.of(new ScreenMetricDefinition(
                        DemoScreenMetricDataProvider.METRIC_REALTIME_KPI,
                        "重复指标",
                        "测试分组",
                        "测试重复",
                        MetricDataShape.KPI,
                        Set.of(ScreenCardType.KPI),
                        1,
                        List.of()
                ));
            }

            @Override
            public ScreenMetricPayload query(Long tenantId, String metricCode, Map<String, Object> params) {
                return new ScreenMetricPayload(metricCode, MetricDataShape.KPI, null, "2026-12-12T08:00:00Z");
            }
        };

        assertThatThrownBy(() -> new ScreenMetricRegistry(List.of(p1, duplicateProvider)))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining(DemoScreenMetricDataProvider.METRIC_REALTIME_KPI);
    }

    @Test
    @DisplayName("默认 24 列预设模板应当完整通过 ScreenSchemaValidator 并可采集全部 4 项零副作用演示指标")
    void shouldValidateDefaultPresetTemplateAndDemoMetrics() {
        SolidExtScreenProperties properties = new SolidExtScreenProperties();
        DemoScreenMetricDataProvider demoProvider = new DemoScreenMetricDataProvider(FIXED_CLOCK);
        ScreenMetricRegistry registry = new ScreenMetricRegistry(List.of(demoProvider));
        ScreenSchemaValidator validator = new ScreenSchemaValidator(properties, registry);

        ScreenSchema template = ScreenPresetTemplateFactory.buildDefaultTemplate();
        ScreenSchema validated = validator.validate(template);
        assertThat(validated.getVersion()).isEqualTo(1);
        assertThat(validated.getWidgets()).hasSize(9);

        ScreenMetricQueryService queryService = new ScreenMetricQueryService(registry, properties, null, FIXED_CLOCK);
        try {
            List<ScreenWidgetMetricResultVO> snapshots = queryService.snapshotWidgets(0L, validated.getWidgets());
            assertThat(snapshots).hasSize(9);
            assertThat(snapshots).allSatisfy(item -> {
                assertThat(item.getErrorMsg()).isNull();
                assertThat(item.getData()).isNotNull();
            });
        } finally {
            queryService.destroy();
        }
    }

    @Test
    @DisplayName("ScreenSchemaValidator 应当精准拦截超体量、超 50 卡、网格越界、非法指标与裸 option/XSS 载荷")
    void shouldRejectInvalidSchemasWithExactResultCodes() {
        SolidExtScreenProperties properties = new SolidExtScreenProperties();
        ScreenMetricRegistry registry = new ScreenMetricRegistry(List.of(new DemoScreenMetricDataProvider(FIXED_CLOCK)));
        ScreenSchemaValidator validator = new ScreenSchemaValidator(properties, registry);

        String baseJson = validator.serializeValidated(ScreenPresetTemplateFactory.buildDefaultTemplate());

        String rawWithOption = baseJson.replace("\"unit\":\"笔\"", "\"option\":{\"series\":[]}");
        assertThatThrownBy(() -> validator.parseAndValidate(rawWithOption, ExtScreenResultCode.SCREEN_SCHEMA_INVALID))
                .isInstanceOf(BusinessException.class)
                .extracting("code")
                .isEqualTo(ExtScreenResultCode.SCREEN_SCHEMA_INVALID.getCode());

        String rawWithFunctionStr = baseJson.replace("\"实时业务监测驾驶舱\"", "\"<script>alert(1)</script>\"");
        assertThatThrownBy(() -> validator.parseAndValidate(rawWithFunctionStr, ExtScreenResultCode.SCREEN_SCHEMA_INVALID))
                .isInstanceOf(BusinessException.class)
                .extracting("code")
                .isEqualTo(ExtScreenResultCode.SCREEN_SCHEMA_INVALID.getCode());

        String oversized = "{\"version\":1,\"canvas\":{\"width\":1920,\"height\":1080,\"columns\":24,"
                + "\"rowHeight\":40,\"gap\":12,\"scaleMode\":\"fit\",\"theme\":\"ateng-screen-dark\","
                + "\"subtitle\":\"" + "a".repeat(530_000) + "\"},\"widgets\":[]}";
        assertThatThrownBy(() -> validator.parseAndValidate(oversized, ExtScreenResultCode.SCREEN_SCHEMA_INVALID))
                .isInstanceOf(BusinessException.class)
                .extracting("code")
                .isEqualTo(ExtScreenResultCode.SCREEN_SCHEMA_INVALID.getCode());

        ScreenSchema over50 = ScreenPresetTemplateFactory.buildBlankSchema(1920, 1080, "ateng-screen-dark");
        List<ScreenWidgetConfig> many = new ArrayList<>();
        ScreenWidgetConfig sampleWidget = ScreenPresetTemplateFactory.buildDefaultTemplate().getWidgets().getFirst();
        for (int i = 0; i < 51; i++) {
            ScreenWidgetConfig copy = copyWidgetWithId(sampleWidget, "w-" + i);
            many.add(copy);
        }
        over50.setWidgets(many);
        assertThatThrownBy(() -> validator.validate(over50))
                .isInstanceOf(BusinessException.class)
                .extracting("code")
                .isEqualTo(ExtScreenResultCode.SCREEN_SCHEMA_INVALID.getCode());

        ScreenSchema gridOverflow = ScreenPresetTemplateFactory.buildDefaultTemplate();
        gridOverflow.getWidgets().getFirst().setX(20);
        gridOverflow.getWidgets().getFirst().setW(6);
        assertThatThrownBy(() -> validator.validate(gridOverflow))
                .isInstanceOf(BusinessException.class)
                .extracting("code")
                .isEqualTo(ExtScreenResultCode.SCREEN_SCHEMA_INVALID.getCode());

        ScreenSchema unknownMetric = ScreenPresetTemplateFactory.buildDefaultTemplate();
        unknownMetric.getWidgets().getFirst().getData().setMetricCode("custom.unregistered");
        assertThatThrownBy(() -> validator.validate(unknownMetric))
                .isInstanceOf(BusinessException.class)
                .extracting("code")
                .isEqualTo(ExtScreenResultCode.SCREEN_METRIC_NOT_ALLOWED.getCode());

        ScreenSchema incompatibleCard = ScreenPresetTemplateFactory.buildDefaultTemplate();
        incompatibleCard.getWidgets().getFirst().getData().setCardType("pie");
        assertThatThrownBy(() -> validator.validate(incompatibleCard))
                .isInstanceOf(BusinessException.class)
                .extracting("code")
                .isEqualTo(ExtScreenResultCode.SCREEN_METRIC_NOT_ALLOWED.getCode());

        ScreenSchema lowInterval = ScreenPresetTemplateFactory.buildDefaultTemplate();
        lowInterval.getWidgets().getFirst().getData().setRefreshIntervalSec(0);
        assertThatThrownBy(() -> validator.validate(lowInterval))
                .isInstanceOf(BusinessException.class)
                .extracting("code")
                .isEqualTo(ExtScreenResultCode.SCREEN_METRIC_NOT_ALLOWED.getCode());
    }

    @Test
    @DisplayName("指标按需预览超时应当抛出 117008，整屏快照单卡超时应当局部降级写入 errorMsg")
    void shouldIsolateMetricQueryTimeoutsInPreviewAndSnapshot() {
        SolidExtScreenProperties properties = new SolidExtScreenProperties();
        properties.setMetricQueryTimeoutSeconds(1);

        SolidMetricDataProvider slowProvider = new SolidMetricDataProvider() {
            @Override
            public List<ScreenMetricDefinition> getDefinitions() {
                return List.of(new ScreenMetricDefinition(
                        "demo.slow",
                        "慢查询指标",
                        "测试分组",
                        "模拟超时",
                        MetricDataShape.KPI,
                        Set.of(ScreenCardType.KPI),
                        1,
                        List.of()
                ));
            }

            @Override
            public ScreenMetricPayload query(Long tenantId, String metricCode, Map<String, Object> params) {
                try {
                    Thread.sleep(1500L);
                } catch (InterruptedException ex) {
                    Thread.currentThread().interrupt();
                }
                return new ScreenMetricPayload(
                        metricCode,
                        MetricDataShape.KPI,
                        new KpiMetricData(BigDecimal.ONE, "个", "flat", BigDecimal.ZERO, BigDecimal.ONE, ""),
                        "2026-12-12T08:00:00Z"
                );
            }
        };

        ScreenMetricRegistry registry = new ScreenMetricRegistry(List.of(
                new DemoScreenMetricDataProvider(FIXED_CLOCK),
                slowProvider
        ));
        ScreenMetricQueryService queryService = new ScreenMetricQueryService(registry, properties, null, FIXED_CLOCK);

        try {
            ScreenMetricPreviewRequest previewReq = new ScreenMetricPreviewRequest();
            previewReq.setMetricCode("demo.slow");
            assertThatThrownBy(() -> queryService.preview(0L, previewReq))
                    .isInstanceOf(BusinessException.class)
                    .extracting("code")
                    .isEqualTo(ExtScreenResultCode.SCREEN_METRIC_QUERY_FAILED.getCode());

            ScreenWidgetConfig fastWidget = ScreenPresetTemplateFactory.buildDefaultTemplate().getWidgets().getFirst();
            ScreenWidgetConfig slowWidget = copyWidgetWithId(fastWidget, "w-slow");
            slowWidget.getData().setMetricCode("demo.slow");
            slowWidget.getData().setParams(Map.of());

            List<ScreenWidgetMetricResultVO> snapshot = queryService.snapshotWidgets(0L, List.of(fastWidget, slowWidget));
            assertThat(snapshot).hasSize(2);
            assertThat(snapshot.get(0).getErrorMsg()).isNull();
            assertThat(snapshot.get(1).getErrorMsg()).isNotBlank();
        } finally {
            queryService.destroy();
        }
    }

    private static ScreenWidgetConfig copyWidgetWithId(ScreenWidgetConfig src, String id) {
        ScreenWidgetConfig copy = new ScreenWidgetConfig();
        copy.setId(id);
        copy.setX(src.getX());
        copy.setY(src.getY());
        copy.setW(src.getW());
        copy.setH(src.getH());
        copy.setMinW(src.getMinW());
        copy.setMinH(src.getMinH());
        copy.setLocked(src.getLocked());
        io.github.atengk.solid.ext.screen.schema.ScreenWidgetData dataCopy =
                new io.github.atengk.solid.ext.screen.schema.ScreenWidgetData();
        dataCopy.setTitle(src.getData().getTitle());
        dataCopy.setCardType(src.getData().getCardType());
        dataCopy.setMetricCode(src.getData().getMetricCode());
        dataCopy.setParams(src.getData().getParams());
        dataCopy.setRefreshIntervalSec(src.getData().getRefreshIntervalSec());
        dataCopy.setVisualConfig(src.getData().getVisualConfig());
        copy.setData(dataCopy);
        return copy;
    }
}
