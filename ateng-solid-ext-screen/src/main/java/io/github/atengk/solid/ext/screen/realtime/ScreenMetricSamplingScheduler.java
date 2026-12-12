package io.github.atengk.solid.ext.screen.realtime;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import io.github.atengk.boot.core.context.TenantContextHolder;
import io.github.atengk.boot.core.util.DigestUtil;
import io.github.atengk.boot.core.util.JsonUtil;
import io.github.atengk.boot.realtime.enums.CoalesceMode;
import io.github.atengk.boot.realtime.group.RealtimeGroupManager;
import io.github.atengk.boot.realtime.model.RealtimeMessage;
import io.github.atengk.boot.realtime.template.RealtimeTemplate;
import io.github.atengk.solid.common.spi.screen.ScreenMetricPayload;
import io.github.atengk.solid.ext.screen.entity.ExtScreen;
import io.github.atengk.solid.ext.screen.enums.ScreenStatusEnum;
import io.github.atengk.solid.ext.screen.mapper.ExtScreenMapper;
import io.github.atengk.solid.ext.screen.properties.SolidExtScreenProperties;
import io.github.atengk.solid.ext.screen.schema.ScreenSchema;
import io.github.atengk.solid.ext.screen.schema.ScreenWidgetConfig;
import io.github.atengk.solid.ext.screen.schema.ScreenWidgetData;
import io.github.atengk.solid.ext.screen.support.ScreenActiveGroupTracker;
import io.github.atengk.solid.ext.screen.support.ScreenMetricRegistry;
import io.github.atengk.solid.ext.screen.support.ScreenSchemaValidator;
import io.github.atengk.solid.ext.screen.vo.ScreenWidgetMetricResultVO;
import io.github.atengk.solid.system.api.service.RemoteTenantService;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.DisposableBean;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.util.CollectionUtils;
import org.springframework.util.StringUtils;

import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.TreeMap;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 实时大屏 1 秒基准按需采样与跨屏去重单点采集调度器。
 * <p>
 * 每轮严格遵循“无人观看零空转”原则（先查 {@code getClusterGroupMemberCount}，{@code <= 0} 直接跳过）；
 * 对到期卡片按 {@code (tenantId, metricCode, canonicalParamsHash)} 跨屏合并并以分布式非阻塞短锁保证单节点采集、
 * {@code 3s} 单卡超时隔离及 {@code LATEST_ONLY} 合流广播。
 * </p>
 *
 * @author Ateng
 * @since 2026-12-12
 */
@Slf4j
public class ScreenMetricSamplingScheduler implements DisposableBean {

    private static final String EVENT_SCREEN_METRICS = "screen:metrics";
    private static final Pattern GROUP_PATTERN = Pattern.compile("^screen:(\\d+):(\\d+):(published|draft)$");

    private final SolidExtScreenProperties properties;
    private final ObjectProvider<RealtimeTemplate> realtimeTemplateProvider;
    private final ObjectProvider<RealtimeGroupManager> groupManagerProvider;
    private final ScreenActiveGroupTracker activeGroupTracker;
    private final ExtScreenMapper extScreenMapper;
    private final ScreenSchemaValidator schemaValidator;
    private final ScreenMetricRegistry metricRegistry;
    private final ScreenClusterLockSupport clusterLockSupport;
    private final ObjectProvider<RemoteTenantService> remoteTenantServiceProvider;
    private final Clock clock;
    private final ExecutorService samplingExecutor;

    private final ConcurrentHashMap<String, Long> lastWidgetSampledAtMs = new ConcurrentHashMap<>();

    /**
     * 构造按需去重单点采样调度器。
     *
     * @param properties                 大屏配置属性
     * @param realtimeTemplateProvider   实时通信模板提供器
     * @param groupManagerProvider       实时群组管理器提供器
     * @param activeGroupTracker         活跃群组跟踪器
     * @param extScreenMapper            大屏主表映射器
     * @param schemaValidator            画布 Schema 解析校验器
     * @param metricRegistry             白名单指标注册表
     * @param clusterLockSupport         集群采样槽短锁支撑
     * @param remoteTenantServiceProvider 可选租户可用性检查服务提供器
     * @param clock                      时钟实例
     */
    public ScreenMetricSamplingScheduler(
            SolidExtScreenProperties properties,
            ObjectProvider<RealtimeTemplate> realtimeTemplateProvider,
            ObjectProvider<RealtimeGroupManager> groupManagerProvider,
            ScreenActiveGroupTracker activeGroupTracker,
            ExtScreenMapper extScreenMapper,
            ScreenSchemaValidator schemaValidator,
            ScreenMetricRegistry metricRegistry,
            ScreenClusterLockSupport clusterLockSupport,
            ObjectProvider<RemoteTenantService> remoteTenantServiceProvider,
            Clock clock
    ) {
        this.properties = properties;
        this.realtimeTemplateProvider = realtimeTemplateProvider;
        this.groupManagerProvider = groupManagerProvider;
        this.activeGroupTracker = activeGroupTracker;
        this.extScreenMapper = extScreenMapper;
        this.schemaValidator = schemaValidator;
        this.metricRegistry = metricRegistry;
        this.clusterLockSupport = clusterLockSupport != null
                ? clusterLockSupport
                : new ScreenClusterLockSupport.LocalNoopLockSupport();
        this.remoteTenantServiceProvider = remoteTenantServiceProvider;
        this.clock = clock != null ? clock : Clock.systemDefaultZone();
        this.samplingExecutor = Executors.newVirtualThreadPerTaskExecutor();
    }

    /**
     * 按配置基础间隔执行一轮按需去重单点采样。
     */
    @Scheduled(fixedDelayString = "${ateng.solid.ext.screen.sampling-poll-interval-ms:1000}")
    public void pollAndBroadcast() {
        RealtimeTemplate realtimeTemplate = realtimeTemplateProvider != null
                ? realtimeTemplateProvider.getIfAvailable()
                : null;
        if (!properties.isEnabled() || !properties.isRealtimeEnabled() || realtimeTemplate == null) {
            return;
        }
        Set<String> candidateGroups = collectCandidateGroups();
        if (candidateGroups.isEmpty()) {
            return;
        }

        // 1. 无人观看零空转：先查在线人数，仅对人数 > 0 的屏幕群组读取画布并过滤到期卡片
        long nowMs = clock.instant().toEpochMilli();
        List<ActiveGroupPlan> activePlans = new ArrayList<>();
        Map<SlotKey, DueSlotTask> deduplicatedSlots = new LinkedHashMap<>();
        RemoteTenantService remoteTenantService = remoteTenantServiceProvider != null
                ? remoteTenantServiceProvider.getIfAvailable()
                : null;

        for (String groupId : candidateGroups) {
            if (realtimeTemplate.getClusterGroupMemberCount(groupId) <= 0) {
                activeGroupTracker.untrack(groupId);
                clearGroupTimestamps(groupId);
                continue;
            }
            GroupCoords coords = parseGroupCoords(groupId);
            if (coords == null) {
                continue;
            }
            if (remoteTenantService != null && !remoteTenantService.isTenantAvailable(coords.tenantId())) {
                continue;
            }
            ScreenSchema schema = loadActiveSchema(coords);
            if (schema == null || CollectionUtils.isEmpty(schema.getWidgets())) {
                continue;
            }

            List<DueWidgetBinding> dueWidgets = new ArrayList<>();
            for (ScreenWidgetConfig widget : schema.getWidgets()) {
                if (widget == null || widget.getData() == null || !StringUtils.hasText(widget.getId())) {
                    continue;
                }
                ScreenWidgetData data = widget.getData();
                int intervalSec = data.getRefreshIntervalSec() != null ? Math.max(1, data.getRefreshIntervalSec()) : 1;
                String widgetStampKey = groupId + "#" + widget.getId();
                Long prevSampled = lastWidgetSampledAtMs.get(widgetStampKey);
                if (prevSampled != null && (nowMs - prevSampled) < intervalSec * 1000L) {
                    continue;
                }

                var optDef = metricRegistry.findDefinition(data.getMetricCode());
                if (optDef.isEmpty()) {
                    continue;
                }
                try {
                    var registered = metricRegistry.requireMetric(data.getMetricCode());
                    Map<String, Object> sanitizedParams =
                            metricRegistry.sanitizeAndValidateParams(registered.definition(), data.getParams());
                    String paramsHash = canonicalParamsHash(sanitizedParams);
                    SlotKey slotKey = new SlotKey(coords.tenantId(), registered.definition().metricCode(), paramsHash);
                    int effectiveMinInterval = Math.max(1, Math.min(intervalSec, Math.max(1, registered.definition().minIntervalSeconds())));

                    DueSlotTask slotTask = deduplicatedSlots.computeIfAbsent(
                            slotKey,
                            key -> new DueSlotTask(key, registered, sanitizedParams, effectiveMinInterval)
                    );
                    dueWidgets.add(new DueWidgetBinding(widget.getId(), widgetStampKey, slotTask));
                } catch (RuntimeException ex) {
                    log.debug("[ExtScreen] 跳过非法卡片指标配置: groupId={}, widget={}", groupId, widget.getId(), ex);
                }
            }

            if (!dueWidgets.isEmpty()) {
                activePlans.add(new ActiveGroupPlan(coords, dueWidgets));
            }
        }

        if (activePlans.isEmpty()) {
            return;
        }

        // 2. 跨屏去重单点抢占与 3 秒隔离超时并发采集
        int timeoutSeconds = Math.max(1, properties.getMetricQueryTimeoutSeconds());
        Map<SlotKey, CompletableFuture<SamplingOutcome>> futures = new LinkedHashMap<>(deduplicatedSlots.size());

        for (DueSlotTask slot : deduplicatedSlots.values()) {
            String lockKey = slot.key().tenantId() + ":" + slot.key().metricCode() + ":" + slot.key().paramsHash();
            long leaseMillis = Math.max(900L, slot.intervalSec() * 900L);
            if (!clusterLockSupport.tryAcquireSamplingSlot(lockKey, leaseMillis)) {
                continue;
            }
            CompletableFuture<SamplingOutcome> future = CompletableFuture.supplyAsync(() -> {
                ScreenMetricPayload payload = TenantContextHolder.runWithTenant(
                        String.valueOf(slot.key().tenantId()),
                        () -> slot.registered().provider().query(
                                slot.key().tenantId(),
                                slot.key().metricCode(),
                                slot.sanitizedParams()
                        )
                );
                return new SamplingOutcome(payload, null);
            }, samplingExecutor).orTimeout(timeoutSeconds, TimeUnit.SECONDS);
            futures.put(slot.key(), future);
        }

        if (futures.isEmpty()) {
            return;
        }

        // 3. 按群组组装可丢弃消息并经 LATEST_ONLY 合流广播
        String fallbackSampledAt = DateTimeFormatter.ISO_INSTANT.format(clock.instant());
        for (ActiveGroupPlan plan : activePlans) {
            List<ScreenWidgetMetricResultVO> items = new ArrayList<>();
            for (DueWidgetBinding binding : plan.dueWidgets()) {
                CompletableFuture<SamplingOutcome> future = futures.get(binding.slot().key());
                if (future == null) {
                    continue;
                }
                lastWidgetSampledAtMs.put(binding.stampKey(), nowMs);
                items.add(resolveWidgetResult(binding, future, fallbackSampledAt));
            }
            if (items.isEmpty()) {
                continue;
            }
            Map<String, Object> frameData = new LinkedHashMap<>(4);
            frameData.put("screenId", String.valueOf(plan.coords().screenId()));
            frameData.put("mode", plan.coords().mode());
            frameData.put("items", items);

            RealtimeMessage<Map<String, Object>> msg = RealtimeMessage.ofDroppable(EVENT_SCREEN_METRICS, frameData);
            msg.setTenantId(String.valueOf(plan.coords().tenantId()));
            realtimeTemplate.sendToGroupCoalesced(
                    plan.coords().groupId(),
                    EVENT_SCREEN_METRICS + ":" + plan.coords().groupId(),
                    msg,
                    CoalesceMode.LATEST_ONLY
            );
        }
    }

    private Set<String> collectCandidateGroups() {
        Set<String> merged = new LinkedHashSet<>(activeGroupTracker.listCandidateGroups());
        RealtimeGroupManager groupManager = groupManagerProvider != null ? groupManagerProvider.getIfAvailable() : null;
        if (groupManager != null) {
            for (String groupId : groupManager.getAllGroupIds()) {
                if (groupId != null && groupId.startsWith("screen:")) {
                    merged.add(groupId);
                }
            }
        }
        return merged;
    }

    private ScreenSchema loadActiveSchema(GroupCoords coords) {
        ExtScreen screen = TenantContextHolder.runWithTenant(String.valueOf(coords.tenantId()), () -> {
            LambdaQueryWrapper<ExtScreen> wrapper = new LambdaQueryWrapper<>();
            wrapper.eq(ExtScreen::getTenantId, coords.tenantId()).eq(ExtScreen::getId, coords.screenId());
            return extScreenMapper.selectOne(wrapper);
        });
        if (screen == null) {
            return null;
        }
        String rawJson;
        if ("published".equals(coords.mode())) {
            if (!ScreenStatusEnum.PUBLISHED.getCode().equals(screen.getStatus())) {
                return null;
            }
            rawJson = screen.getPublishedSchemaJson();
        } else {
            rawJson = screen.getDraftSchemaJson();
        }
        if (!StringUtils.hasText(rawJson)) {
            return null;
        }
        return schemaValidator.parseStoredNullable(rawJson);
    }

    private void clearGroupTimestamps(String groupId) {
        String prefix = groupId + "#";
        lastWidgetSampledAtMs.keySet().removeIf(k -> k.startsWith(prefix));
    }

    private static GroupCoords parseGroupCoords(String groupId) {
        Matcher matcher = GROUP_PATTERN.matcher(groupId);
        if (!matcher.matches()) {
            return null;
        }
        try {
            long tenantId = Long.parseLong(matcher.group(1));
            long screenId = Long.parseLong(matcher.group(2));
            return new GroupCoords(groupId, tenantId, screenId, matcher.group(3));
        } catch (NumberFormatException ex) {
            return null;
        }
    }

    private static String canonicalParamsHash(Map<String, Object> params) {
        if (CollectionUtils.isEmpty(params)) {
            return "empty";
        }
        TreeMap<String, Object> sorted = new TreeMap<>(params);
        String json = JsonUtil.toJsonString(sorted);
        return DigestUtil.sha256Hex(json.getBytes(StandardCharsets.UTF_8)).substring(0, 16);
    }

    private static ScreenWidgetMetricResultVO resolveWidgetResult(
            DueWidgetBinding binding,
            CompletableFuture<SamplingOutcome> future,
            String fallbackSampledAt
    ) {
        String metricCode = binding.slot().key().metricCode();
        try {
            SamplingOutcome outcome = future.join();
            ScreenMetricPayload payload = outcome.payload();
            if (payload == null) {
                return new ScreenWidgetMetricResultVO(
                        binding.widgetKey(),
                        metricCode,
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
                    outcome.errorMsg()
            );
        } catch (CompletionException ex) {
            Throwable cause = ex.getCause();
            String errorMsg = cause instanceof TimeoutException ? "指标采样超时" : "指标采样执行失败";
            return new ScreenWidgetMetricResultVO(
                    binding.widgetKey(),
                    metricCode,
                    null,
                    null,
                    fallbackSampledAt,
                    errorMsg
            );
        }
    }

    @Override
    public void destroy() {
        samplingExecutor.shutdownNow();
    }

    private record GroupCoords(String groupId, long tenantId, long screenId, String mode) {
    }

    private record SlotKey(long tenantId, String metricCode, String paramsHash) {
        @Override
        public boolean equals(Object o) {
            if (this == o) {
                return true;
            }
            if (!(o instanceof SlotKey other)) {
                return false;
            }
            return tenantId == other.tenantId
                    && Objects.equals(metricCode, other.metricCode)
                    && Objects.equals(paramsHash, other.paramsHash);
        }

        @Override
        public int hashCode() {
            return Objects.hash(tenantId, metricCode, paramsHash);
        }
    }

    private record DueSlotTask(
            SlotKey key,
            ScreenMetricRegistry.RegisteredMetric registered,
            Map<String, Object> sanitizedParams,
            int intervalSec
    ) {
    }

    private record DueWidgetBinding(String widgetKey, String stampKey, DueSlotTask slot) {
    }

    private record ActiveGroupPlan(GroupCoords coords, List<DueWidgetBinding> dueWidgets) {
    }

    private record SamplingOutcome(ScreenMetricPayload payload, String errorMsg) {
    }
}
