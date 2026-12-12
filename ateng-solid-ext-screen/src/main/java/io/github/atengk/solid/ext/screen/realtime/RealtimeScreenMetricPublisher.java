package io.github.atengk.solid.ext.screen.realtime;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import io.github.atengk.boot.core.context.TenantContextHolder;
import io.github.atengk.boot.realtime.enums.CoalesceMode;
import io.github.atengk.boot.realtime.model.RealtimeMessage;
import io.github.atengk.boot.realtime.template.RealtimeTemplate;
import io.github.atengk.solid.common.constant.SolidConstants;
import io.github.atengk.solid.common.spi.screen.ScreenMetricDefinition;
import io.github.atengk.solid.common.spi.screen.ScreenMetricPayload;
import io.github.atengk.solid.common.spi.screen.ScreenMetricPublisher;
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
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;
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
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 实时数据大屏事件驱动指标推流实现，替换 {@code common} 中的 {@code NoopScreenMetricPublisher}。
 * <p>
 * 处于活跃事务内部时自动挂接 {@code afterCommit} 异步提交后推流，定位指定租户在线有观众且引用了目标
 * {@code metricCode} 的大屏群组，组装 {@code RealtimeMessage.ofDroppable("screen:metrics", ...)}
 * 经 {@code LATEST_ONLY} 合流窗口送达订阅终端。
 * </p>
 *
 * @author Ateng
 * @since 2026-12-12
 */
@Slf4j
@RequiredArgsConstructor
public class RealtimeScreenMetricPublisher implements ScreenMetricPublisher {

    public static final String EVENT_SCREEN_METRICS = "screen:metrics";
    private static final Pattern GROUP_PATTERN = Pattern.compile("^screen:(\\d+):(\\d+):(published|draft)$");

    private final SolidExtScreenProperties properties;
    private final ObjectProvider<RealtimeTemplate> realtimeTemplateProvider;
    private final ScreenActiveGroupTracker activeGroupTracker;
    private final ExtScreenMapper extScreenMapper;
    private final ScreenSchemaValidator schemaValidator;
    private final ScreenMetricRegistry metricRegistry;
    private final Clock clock;

    @Override
    public void publish(Long tenantId, String metricCode, Map<String, Object> params, Object data) {
        if (!properties.isRealtimeEnabled() || !StringUtils.hasText(metricCode)) {
            return;
        }
        ScreenMetricDefinition def = metricRegistry.findDefinition(metricCode).orElse(null);
        if (def == null) {
            log.warn("[ExtScreen] 忽略未注册指标的主动推流请求: metricCode={}", metricCode);
            return;
        }
        ScreenMetricPayload payload = new ScreenMetricPayload(
                def.metricCode(),
                def.dataShape(),
                data,
                DateTimeFormatter.ISO_INSTANT.format(clock.instant())
        );
        publish(tenantId, def.metricCode(), params, payload);
    }

    @Override
    public void publish(Long tenantId, String metricCode, Map<String, Object> params, ScreenMetricPayload payload) {
        if (!properties.isRealtimeEnabled() || !StringUtils.hasText(metricCode) || payload == null) {
            return;
        }
        long safeTenantId = tenantId != null ? tenantId : SolidConstants.PLATFORM_TENANT_ID;
        String cleanCode = metricCode.trim();
        Map<String, Object> safeParams = params != null ? new LinkedHashMap<>(params) : Collections.emptyMap();

        Runnable task = () -> doPublish(safeTenantId, cleanCode, safeParams, payload);
        if (TransactionSynchronizationManager.isSynchronizationActive()) {
            TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
                @Override
                public void afterCommit() {
                    task.run();
                }
            });
        } else {
            task.run();
        }
    }

    private void doPublish(
            long tenantId,
            String metricCode,
            Map<String, Object> filterParams,
            ScreenMetricPayload payload
    ) {
        RealtimeTemplate template = realtimeTemplateProvider.getIfAvailable();
        if (template == null) {
            return;
        }
        Set<String> candidates = activeGroupTracker.listCandidateGroups();
        if (CollectionUtils.isEmpty(candidates)) {
            return;
        }

        String tenantPrefix = "screen:" + tenantId + ":";
        for (String groupId : candidates) {
            if (!groupId.startsWith(tenantPrefix)) {
                continue;
            }
            if (template.getClusterGroupMemberCount(groupId) <= 0) {
                continue;
            }
            Matcher matcher = GROUP_PATTERN.matcher(groupId);
            if (!matcher.matches()) {
                continue;
            }
            long screenId = Long.parseLong(matcher.group(2));
            String mode = matcher.group(3);
            pushMatchingWidgets(template, groupId, tenantId, screenId, mode, metricCode, filterParams, payload);
        }
    }

    private void pushMatchingWidgets(
            RealtimeTemplate template,
            String groupId,
            long tenantId,
            long screenId,
            String mode,
            String metricCode,
            Map<String, Object> filterParams,
            ScreenMetricPayload payload
    ) {
        ExtScreen screen = TenantContextHolder.runWithTenant(String.valueOf(tenantId), () -> {
            LambdaQueryWrapper<ExtScreen> wrapper = new LambdaQueryWrapper<>();
            wrapper.eq(ExtScreen::getTenantId, tenantId).eq(ExtScreen::getId, screenId);
            return extScreenMapper.selectOne(wrapper);
        });
        if (screen == null) {
            return;
        }
        String rawJson = "published".equals(mode)
                ? (ScreenStatusEnum.PUBLISHED.getCode().equals(screen.getStatus()) ? screen.getPublishedSchemaJson() : null)
                : screen.getDraftSchemaJson();
        if (!StringUtils.hasText(rawJson)) {
            return;
        }

        ScreenSchema schema = schemaValidator.parseStoredNullable(rawJson);
        if (schema == null || CollectionUtils.isEmpty(schema.getWidgets())) {
            return;
        }

        List<ScreenWidgetMetricResultVO> matchedItems = new ArrayList<>();
        for (ScreenWidgetConfig widget : schema.getWidgets()) {
            if (widget == null || widget.getData() == null) {
                continue;
            }
            ScreenWidgetData data = widget.getData();
            if (!metricCode.equals(data.getMetricCode())) {
                continue;
            }
            if (!filterParams.isEmpty() && !paramsMatch(data.getParams(), filterParams)) {
                continue;
            }
            matchedItems.add(new ScreenWidgetMetricResultVO(
                    widget.getId(),
                    payload.metricCode(),
                    payload.dataShape(),
                    payload.data(),
                    payload.sampledAt(),
                    null
            ));
        }

        if (matchedItems.isEmpty()) {
            return;
        }

        Map<String, Object> frameData = new LinkedHashMap<>(4);
        frameData.put("screenId", String.valueOf(screenId));
        frameData.put("mode", mode);
        frameData.put("items", matchedItems);

        RealtimeMessage<Map<String, Object>> msg = RealtimeMessage.ofDroppable(EVENT_SCREEN_METRICS, frameData);
        msg.setTenantId(String.valueOf(tenantId));
        template.sendToGroupCoalesced(groupId, EVENT_SCREEN_METRICS + ":" + groupId, msg, CoalesceMode.LATEST_ONLY);
    }

    private static boolean paramsMatch(Map<String, Object> widgetParams, Map<String, Object> eventParams) {
        Map<String, Object> left = widgetParams != null ? widgetParams : Collections.emptyMap();
        for (Map.Entry<String, Object> entry : eventParams.entrySet()) {
            Object actual = left.get(entry.getKey());
            if (!Objects.equals(String.valueOf(actual), String.valueOf(entry.getValue()))) {
                return false;
            }
        }
        return true;
    }
}
