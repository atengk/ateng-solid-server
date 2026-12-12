package io.github.atengk.solid.ext.screen.service;

import io.github.atengk.boot.core.context.TenantContextHolder;
import io.github.atengk.boot.core.exception.BusinessException;
import io.github.atengk.solid.common.constant.SolidConstants;
import io.github.atengk.solid.common.properties.SolidTenantProperties;
import io.github.atengk.solid.common.spi.screen.ScreenMetricDefinition;
import io.github.atengk.solid.common.spi.screen.ScreenMetricPayload;
import io.github.atengk.solid.ext.screen.enums.ExtScreenResultCode;
import io.github.atengk.solid.ext.screen.properties.SolidExtScreenProperties;
import io.github.atengk.solid.ext.screen.request.ScreenMetricPreviewRequest;
import io.github.atengk.solid.ext.screen.schema.ScreenWidgetConfig;
import io.github.atengk.solid.ext.screen.schema.ScreenWidgetData;
import io.github.atengk.solid.ext.screen.support.ScreenContextSupport;
import io.github.atengk.solid.ext.screen.support.ScreenMetricRegistry;
import io.github.atengk.solid.ext.screen.vo.ScreenMetricGroupVO;
import io.github.atengk.solid.ext.screen.vo.ScreenWidgetMetricResultVO;
import org.springframework.beans.factory.DisposableBean;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.util.CollectionUtils;
import org.springframework.util.StringUtils;

import java.time.Clock;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;

/**
 * 大屏白名单指标目录聚合、设计态按需预览及首帧批量采集服务（强制执行 3 秒异步隔离超时与跨卡去重）。
 *
 * @author Ateng
 * @since 2026-12-12
 */
public class ScreenMetricQueryService implements DisposableBean {

    private static final int MAX_PREVIEW_ITEMS = 50;

    private final ScreenMetricRegistry metricRegistry;
    private final SolidExtScreenProperties properties;
    private final ObjectProvider<SolidTenantProperties> tenantPropertiesProvider;
    private final Clock clock;
    private final ExecutorService metricQueryExecutor;

    /**
     * 构造指标采集与预览服务。
     *
     * @param metricRegistry           白名单指标注册表
     * @param properties               大屏扩展配置属性
     * @param tenantPropertiesProvider 多租户全局属性提供器
     * @param clock                    确定性时钟实例
     */
    public ScreenMetricQueryService(
            ScreenMetricRegistry metricRegistry,
            SolidExtScreenProperties properties,
            ObjectProvider<SolidTenantProperties> tenantPropertiesProvider,
            Clock clock
    ) {
        this.metricRegistry = metricRegistry;
        this.properties = properties;
        this.tenantPropertiesProvider = tenantPropertiesProvider;
        this.clock = clock != null ? clock : Clock.systemDefaultZone();
        this.metricQueryExecutor = Executors.newVirtualThreadPerTaskExecutor();
    }

    /**
     * 按分组汇总并返回当前容器已注册的全部白名单指标目录。
     *
     * @return 分组指标目录集合（永不为 {@code null}）
     */
    public List<ScreenMetricGroupVO> listCatalogGroups() {
        List<ScreenMetricDefinition> defs = metricRegistry.listDefinitions();
        if (CollectionUtils.isEmpty(defs)) {
            return Collections.emptyList();
        }
        Map<String, List<ScreenMetricDefinition>> grouped = new LinkedHashMap<>();
        for (ScreenMetricDefinition def : defs) {
            String groupName = StringUtils.hasText(def.group()) ? def.group().trim() : "默认分组";
            grouped.computeIfAbsent(groupName, key -> new ArrayList<>()).add(def);
        }
        List<ScreenMetricGroupVO> result = new ArrayList<>(grouped.size());
        grouped.forEach((group, list) -> result.add(new ScreenMetricGroupVO(group, List.copyOf(list))));
        return result;
    }

    /**
     * 基于当前工作租户上下文执行设计器按需白名单指标预览（带 3 秒超时隔离）。
     *
     * @param request 预览请求
     * @return 指标数据预览结果集合
     */
    public List<ScreenWidgetMetricResultVO> preview(ScreenMetricPreviewRequest request) {
        SolidTenantProperties tenantProps = tenantPropertiesProvider != null
                ? tenantPropertiesProvider.getIfAvailable()
                : null;
        return preview(ScreenContextSupport.requireEffectiveTenantId(tenantProps), request);
    }

    /**
     * 执行设计器按需单卡或批量白名单指标预览（强制 3 秒超时隔离，失败统一抛出业务异常）。
     *
     * @param tenantId 权威工作租户主键
     * @param request  预览请求
     * @return 预览采集结果集合
     */
    public List<ScreenWidgetMetricResultVO> preview(Long tenantId, ScreenMetricPreviewRequest request) {
        List<QuerySpec> specs = resolvePreviewSpecs(request);
        List<CompletableFuture<ScreenWidgetMetricResultVO>> futures = new ArrayList<>(specs.size());

        for (QuerySpec spec : specs) {
            CompletableFuture<ScreenWidgetMetricResultVO> future = CompletableFuture.supplyAsync(
                    () -> executeQueryStrict(tenantId, spec),
                    metricQueryExecutor
            ).orTimeout(Math.max(1, properties.getMetricQueryTimeoutSeconds()), TimeUnit.SECONDS);
            futures.add(future);
        }

        List<ScreenWidgetMetricResultVO> results = new ArrayList<>(specs.size());
        for (CompletableFuture<ScreenWidgetMetricResultVO> future : futures) {
            results.add(unwrapPreviewFuture(future));
        }
        return results;
    }

    /**
     * 批量采样大屏全部卡片最新指标值（按 {@code metricCode + canonicalParams} 去重，单卡失败降级写入 {@code errorMsg}）。
     *
     * @param tenantId 权威工作租户主键
     * @param widgets  卡片列表
     * @return 按画布卡片顺序返回的结果列表（永不为 {@code null}）
     */
    public List<ScreenWidgetMetricResultVO> snapshotWidgets(Long tenantId, List<ScreenWidgetConfig> widgets) {
        if (CollectionUtils.isEmpty(widgets)) {
            return Collections.emptyList();
        }
        long safeTenant = tenantId != null ? tenantId : SolidConstants.PLATFORM_TENANT_ID;
        int timeoutSeconds = Math.max(1, properties.getMetricQueryTimeoutSeconds());

        Map<DedupKey, CompletableFuture<ScreenMetricPayload>> sharedFutures = new LinkedHashMap<>();
        List<WidgetBinding> bindings = new ArrayList<>(widgets.size());

        for (ScreenWidgetConfig widget : widgets) {
            if (widget == null || widget.getData() == null) {
                continue;
            }
            ScreenWidgetData data = widget.getData();
            String widgetKey = widget.getId();
            String metricCode = data.getMetricCode();
            try {
                ScreenMetricRegistry.RegisteredMetric registered = metricRegistry.requireMetric(metricCode);
                Map<String, Object> sanitizedParams =
                        metricRegistry.sanitizeAndValidateParams(registered.definition(), data.getParams());
                DedupKey dedupKey = new DedupKey(registered.definition().metricCode(), sanitizedParams);
                CompletableFuture<ScreenMetricPayload> future = sharedFutures.computeIfAbsent(
                        dedupKey,
                        key -> CompletableFuture.supplyAsync(
                                () -> TenantContextHolder.runWithTenant(
                                        String.valueOf(safeTenant),
                                        () -> registered.provider().query(safeTenant, key.metricCode(), key.params())
                                ),
                                metricQueryExecutor
                        ).orTimeout(timeoutSeconds, TimeUnit.SECONDS)
                );
                bindings.add(new WidgetBinding(widgetKey, registered.definition().metricCode(), future, null));
            } catch (BusinessException ex) {
                bindings.add(new WidgetBinding(widgetKey, metricCode, null, ex.getMsg()));
            }
        }

        String fallbackSampledAt = DateTimeFormatter.ISO_INSTANT.format(clock.instant());
        List<ScreenWidgetMetricResultVO> results = new ArrayList<>(bindings.size());
        for (WidgetBinding binding : bindings) {
            results.add(resolveBindingResult(binding, fallbackSampledAt));
        }
        return results;
    }

    private List<QuerySpec> resolvePreviewSpecs(ScreenMetricPreviewRequest request) {
        if (request == null) {
            throw new BusinessException(ExtScreenResultCode.SCREEN_METRIC_NOT_ALLOWED, "指标预览请求不能为空");
        }
        List<ScreenMetricPreviewRequest.PreviewItem> rawItems = request.getItems();
        if (CollectionUtils.isEmpty(rawItems)) {
            if (!StringUtils.hasText(request.getMetricCode())) {
                throw new BusinessException(ExtScreenResultCode.SCREEN_METRIC_NOT_ALLOWED, "metricCode 不能为空");
            }
            ScreenMetricPreviewRequest.PreviewItem single = new ScreenMetricPreviewRequest.PreviewItem();
            single.setWidgetKey(ScreenContextSupport.trimToNull(request.getWidgetKey()));
            single.setMetricCode(request.getMetricCode());
            single.setParams(request.getParams());
            rawItems = List.of(single);
        }
        if (rawItems.size() > MAX_PREVIEW_ITEMS) {
            throw new BusinessException(
                    ExtScreenResultCode.SCREEN_SCHEMA_INVALID,
                    "单次预览指标数量不得超过 " + MAX_PREVIEW_ITEMS
            );
        }

        List<QuerySpec> specs = new ArrayList<>(rawItems.size());
        for (ScreenMetricPreviewRequest.PreviewItem item : rawItems) {
            if (item == null) {
                throw new BusinessException(ExtScreenResultCode.SCREEN_METRIC_NOT_ALLOWED, "预览项不能为空");
            }
            ScreenMetricRegistry.RegisteredMetric registered = metricRegistry.requireMetric(item.getMetricCode());
            Map<String, Object> sanitizedParams =
                    metricRegistry.sanitizeAndValidateParams(registered.definition(), item.getParams());
            String widgetKey = ScreenContextSupport.trimToNull(item.getWidgetKey());
            specs.add(new QuerySpec(widgetKey != null ? widgetKey : registered.definition().metricCode(), registered, sanitizedParams));
        }
        return specs;
    }

    private ScreenWidgetMetricResultVO executeQueryStrict(Long tenantId, QuerySpec spec) {
        long safeTenant = tenantId != null ? tenantId : SolidConstants.PLATFORM_TENANT_ID;
        ScreenMetricPayload payload = TenantContextHolder.runWithTenant(
                String.valueOf(safeTenant),
                () -> spec.registered().provider().query(
                        safeTenant,
                        spec.registered().definition().metricCode(),
                        spec.sanitizedParams()
                )
        );
        if (payload == null) {
            throw new BusinessException(
                    ExtScreenResultCode.SCREEN_METRIC_QUERY_FAILED,
                    "指标提供者返回空载荷: " + spec.registered().definition().metricCode()
            );
        }
        return new ScreenWidgetMetricResultVO(
                spec.widgetKey(),
                payload.metricCode(),
                payload.dataShape(),
                payload.data(),
                payload.sampledAt(),
                null
        );
    }

    private static ScreenWidgetMetricResultVO unwrapPreviewFuture(
            CompletableFuture<ScreenWidgetMetricResultVO> future
    ) {
        try {
            return future.join();
        } catch (CompletionException ex) {
            Throwable cause = ex.getCause();
            if (cause instanceof BusinessException bizEx) {
                throw bizEx;
            }
            if (cause instanceof TimeoutException) {
                throw new BusinessException(
                        ExtScreenResultCode.SCREEN_METRIC_QUERY_FAILED,
                        "指标按需预览采样超时",
                        cause
                );
            }
            throw new BusinessException(
                    ExtScreenResultCode.SCREEN_METRIC_QUERY_FAILED,
                    "指标按需预览执行失败",
                    cause
            );
        }
    }

    private static ScreenWidgetMetricResultVO resolveBindingResult(
            WidgetBinding binding,
            String fallbackSampledAt
    ) {
        if (binding.directErrorMsg() != null || binding.future() == null) {
            return new ScreenWidgetMetricResultVO(
                    binding.widgetKey(),
                    binding.metricCode(),
                    null,
                    null,
                    fallbackSampledAt,
                    binding.directErrorMsg() != null ? binding.directErrorMsg() : "指标配置异常"
            );
        }
        try {
            ScreenMetricPayload payload = binding.future().join();
            if (payload == null) {
                return new ScreenWidgetMetricResultVO(
                        binding.widgetKey(),
                        binding.metricCode(),
                        null,
                        null,
                        fallbackSampledAt,
                        "指标返回空载荷"
                );
            }
            return new ScreenWidgetMetricResultVO(
                    binding.widgetKey(),
                    payload.metricCode(),
                    payload.dataShape(),
                    payload.data(),
                    payload.sampledAt(),
                    null
            );
        } catch (CompletionException ex) {
            Throwable cause = ex.getCause();
            String errorMsg;
            if (cause instanceof TimeoutException) {
                errorMsg = "指标采样超时";
            } else if (cause instanceof BusinessException bizEx) {
                errorMsg = bizEx.getMsg();
            } else {
                errorMsg = "指标采样执行失败";
            }
            return new ScreenWidgetMetricResultVO(
                    binding.widgetKey(),
                    binding.metricCode(),
                    null,
                    null,
                    fallbackSampledAt,
                    errorMsg
            );
        }
    }

    @Override
    public void destroy() {
        metricQueryExecutor.shutdownNow();
    }

    private record QuerySpec(
            String widgetKey,
            ScreenMetricRegistry.RegisteredMetric registered,
            Map<String, Object> sanitizedParams
    ) {
    }

    private record DedupKey(String metricCode, Map<String, Object> params) {
        @Override
        public boolean equals(Object o) {
            if (this == o) {
                return true;
            }
            if (!(o instanceof DedupKey other)) {
                return false;
            }
            return Objects.equals(metricCode, other.metricCode) && Objects.equals(params, other.params);
        }

        @Override
        public int hashCode() {
            return Objects.hash(metricCode, params);
        }
    }

    private record WidgetBinding(
            String widgetKey,
            String metricCode,
            CompletableFuture<ScreenMetricPayload> future,
            String directErrorMsg
    ) {
    }
}
