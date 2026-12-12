package io.github.atengk.solid.ext.open.platform.service;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import io.github.atengk.boot.core.context.TenantContextHolder;
import io.github.atengk.boot.core.exception.BusinessException;
import io.github.atengk.boot.core.model.PageResult;
import io.github.atengk.boot.mybatisplus.util.PageUtil;
import io.github.atengk.boot.webhook.core.WebhookJsonSerializer;
import io.github.atengk.boot.webhook.enums.WebhookDeliveryStatus;
import io.github.atengk.boot.webhook.enums.WebhookFailureCategory;
import io.github.atengk.boot.webhook.model.WebhookDeliveryRequest;
import io.github.atengk.boot.webhook.model.WebhookDeliveryResult;
import io.github.atengk.boot.webhook.model.WebhookEndpoint;
import io.github.atengk.boot.webhook.model.WebhookEventEnvelope;
import io.github.atengk.boot.webhook.retry.WebhookBackoffCalculator;
import io.github.atengk.boot.webhook.template.WebhookTemplate;
import io.github.atengk.solid.common.constant.SolidConstants;
import io.github.atengk.solid.common.properties.SolidTenantProperties;
import io.github.atengk.solid.common.spi.open.OpenWebhookEventPublisher;
import io.github.atengk.solid.ext.open.platform.entity.ExtOpenWebhook;
import io.github.atengk.solid.ext.open.platform.entity.ExtOpenWebhookLog;
import io.github.atengk.solid.ext.open.platform.enums.ExtOpenPlatformResultCode;
import io.github.atengk.solid.ext.open.platform.enums.OpenWebhookDeliveryStatusEnum;
import io.github.atengk.solid.ext.open.platform.enums.OpenWebhookStatusEnum;
import io.github.atengk.solid.ext.open.platform.mapper.ExtOpenWebhookLogMapper;
import io.github.atengk.solid.ext.open.platform.mapper.ExtOpenWebhookMapper;
import io.github.atengk.solid.ext.open.platform.properties.SolidExtOpenPlatformProperties;
import io.github.atengk.solid.ext.open.platform.request.OpenWebhookLogPageQuery;
import io.github.atengk.solid.ext.open.platform.support.BuiltinOpenWebhookEventDescriptor;
import io.github.atengk.solid.ext.open.platform.support.OpenPlatformCacheService;
import io.github.atengk.solid.ext.open.platform.support.OpenPlatformContextSupport;
import io.github.atengk.solid.ext.open.platform.support.OpenWebhookSupport;
import io.github.atengk.solid.ext.open.platform.vo.OpenWebhookLogVO;
import io.github.atengk.solid.ext.open.platform.vo.OpenWebhookTestResultVO;
import io.github.atengk.solid.system.api.service.RemoteTenantService;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.slf4j.MDC;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.util.CollectionUtils;
import org.springframework.util.StringUtils;

import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.Executor;

/**
 * 出站 Webhook 事件异步发布、全链路 SSRF 防护投递、熔断静默计数、退避重试投递、不可变重放与台账查询引擎（零 Servlet 依赖）。
 * <p>
 * 事务中发布事件严格挂接 {@link TransactionSynchronization#afterCommit()}，确保业务回滚绝不外发幽灵事件；
 * 全部正式投递、重试与重放复用同一份统一 JSON 信封规范与双密钥签名能力。
 * </p>
 *
 * @author Ateng
 * @since 2026-12-12
 */
@Slf4j
@RequiredArgsConstructor
public class OpenWebhookDeliveryService implements OpenWebhookEventPublisher {

    private static final int MAX_RESPONSE_SNIPPET_LENGTH = 4096;
    private static final int MAX_ERROR_MESSAGE_LENGTH = 512;
    private static final int MAX_RESOLVED_IP_LENGTH = 64;
    private static final int MAX_TRACE_ID_LENGTH = 64;
    private static final int MAX_RETRY_AFTER_PARSE_LENGTH = 128;
    private static final Duration FALLBACK_RETRY_DELAY = Duration.ofSeconds(10);

    private final ExtOpenWebhookMapper webhookMapper;
    private final ExtOpenWebhookLogMapper webhookLogMapper;
    private final OpenPlatformCacheService cacheService;
    private final WebhookTemplate webhookTemplate;
    private final WebhookJsonSerializer webhookJsonSerializer;
    private final SolidExtOpenPlatformProperties properties;
    private final ObjectProvider<SolidTenantProperties> tenantPropertiesProvider;
    private final ObjectProvider<RemoteTenantService> remoteTenantServiceProvider;
    private final Executor webhookExecutor;
    private final Clock clock;

    @Override
    public void publish(Long tenantId, String eventType, Object data) {
        publish(tenantId, null, eventType, data);
    }

    @Override
    public void publish(Long tenantId, String eventId, String eventType, Object data) {
        String normalizedEventType = OpenPlatformContextSupport.trimToNull(eventType);
        if (normalizedEventType == null || !properties.isEnabled()) {
            return;
        }
        long effectiveTenantId = tenantId != null ? tenantId : SolidConstants.PLATFORM_TENANT_ID;
        String finalEventId = OpenPlatformContextSupport.trimToNull(eventId);
        if (finalEventId == null) {
            finalEventId = generateEventId();
        }
        String traceId = MDC.get("traceId");
        String resolvedEventId = finalEventId;

        Runnable dispatchTask = () -> submitAsyncDispatch(
                effectiveTenantId, resolvedEventId, normalizedEventType, data, traceId
        );
        if (TransactionSynchronizationManager.isSynchronizationActive()) {
            TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
                @Override
                public void afterCommit() {
                    dispatchTask.run();
                }
            });
            return;
        }
        dispatchTask.run();
    }

    /**
     * 立即在当前线程执行事件匹配与分发（事务已提交并进入异步工作线程后调用）。
     *
     * @param tenantId  目标租户主键
     * @param eventId   全局唯一事件标识
     * @param eventType 事件类型编码
     * @param data      业务载荷对象
     * @param traceId   上游链路追踪 ID（可空）
     */
    public void dispatchEventNow(
            long tenantId,
            String eventId,
            String eventType,
            Object data,
            String traceId
    ) {
        if (!isTenantAvailableForOutbound(tenantId)) {
            log.debug("租户当前不可用，跳过出站 Webhook 投递: tenantId={}, eventType={}", tenantId, eventType);
            return;
        }
        List<ExtOpenWebhook> tenantWebhooks = cacheService.listTenantWebhooks(tenantId);
        if (CollectionUtils.isEmpty(tenantWebhooks)) {
            return;
        }

        List<ExtOpenWebhook> matchedWebhooks = tenantWebhooks.stream()
                .filter(hook -> hook != null && matchesSubscribedEvent(hook, eventType))
                .toList();
        if (matchedWebhooks.isEmpty()) {
            return;
        }

        byte[] rawBytes = serializeEnvelope(eventId, eventType, tenantId, data);
        String payloadJson = new String(rawBytes, StandardCharsets.UTF_8);

        for (ExtOpenWebhook webhook : matchedWebhooks) {
            String status = OpenPlatformContextSupport.trimUpperToNull(webhook.getStatus());
            if (OpenWebhookStatusEnum.DISABLED.getCode().equals(status)) {
                continue;
            }
            if (OpenWebhookStatusEnum.CIRCUIT_OPEN.getCode().equals(status)) {
                recordCircuitOpenSkipped(webhook);
                continue;
            }
            if (OpenWebhookStatusEnum.ACTIVE.getCode().equals(status)) {
                deliverFormalFirstAttempt(webhook, eventId, eventType, rawBytes, payloadJson, traceId);
            }
        }
    }

    /**
     * 执行管理台触发的同步测试推送（{@code is_test = 1}）：
     * 走完整 SSRF 防护与真实双签名发送，记录 {@code is_test = 1} 台账，绝不影响熔断失败计数或进入重试队列。
     *
     * @param webhook 目标订阅端点实体
     * @return 即时测试投递结果视图
     */
    public OpenWebhookTestResultVO executeTestDelivery(ExtOpenWebhook webhook) {
        LocalDateTime now = now();
        String eventId = generateEventId();
        String eventType = BuiltinOpenWebhookEventDescriptor.EVENT_OPEN_PING_TEST;
        long tenantId = webhook.getTenantId() != null ? webhook.getTenantId() : SolidConstants.PLATFORM_TENANT_ID;
        byte[] rawBytes = serializeEnvelope(
                eventId,
                eventType,
                tenantId,
                Map.of("message", "pong", "webhookId", String.valueOf(webhook.getId()))
        );
        String payloadJson = new String(rawBytes, StandardCharsets.UTF_8);

        WebhookEndpoint endpoint = OpenWebhookSupport.buildWebhookEndpoint(webhook, now);
        WebhookDeliveryRequest request = WebhookDeliveryRequest.builder()
                .endpoint(endpoint)
                .rawPayload(rawBytes)
                .eventId(eventId)
                .eventType(eventType)
                .tenantId(String.valueOf(tenantId))
                .attempt(1)
                .maxAttempts(1)
                .readTimeout(endpoint.getReadTimeout())
                .build();

        WebhookDeliveryResult result = executeDeliverySafely(request, webhook.getTargetUrl());
        boolean success = result.isSuccess();
        String deliveryStatus = success
                ? OpenWebhookDeliveryStatusEnum.SUCCESS.getCode()
                : OpenWebhookDeliveryStatusEnum.DEAD_LETTER.getCode();

        ExtOpenWebhookLog logEntity = buildNewLogEntity(
                webhook, eventId, eventType, payloadJson, result, deliveryStatus, 0, 0, null, 1, null, MDC.get("traceId"), now
        );
        TenantContextHolder.runWithTenant(tenantId, () -> webhookLogMapper.insert(logEntity));

        return OpenWebhookTestResultVO.builder()
                .logId(logEntity.getId())
                .eventId(eventId)
                .success(success)
                .deliveryStatus(deliveryStatus)
                .httpStatus(result.getHttpStatus())
                .failureCategory(formatFailureCategory(result.getFailureCategory()))
                .resolvedIp(OpenPlatformContextSupport.truncate(result.getResolvedIp(), MAX_RESOLVED_IP_LENGTH))
                .durationMs(extractDurationMs(result))
                .responseSnippet(OpenPlatformContextSupport.truncate(result.getResponseBodySnippet(), MAX_RESPONSE_SNIPPET_LENGTH))
                .errorMessage(OpenPlatformContextSupport.truncate(result.getErrorMessage(), MAX_ERROR_MESSAGE_LENGTH))
                .occurredTime(now)
                .build();
    }

    /**
     * 执行后台租约调度器已 CAS 抢占的退避重试任务（保持原 {@code eventId} 与 {@code payloadJson} 一字不改）。
     *
     * @param claimedLog 已通过 CAS 切换为 {@code RETRYING} 的日志实体
     */
    public void executeClaimedRetry(ExtOpenWebhookLog claimedLog) {
        if (claimedLog == null || claimedLog.getId() == null) {
            return;
        }
        LocalDateTime now = now();
        ExtOpenWebhook webhook = TenantContextHolder.runWithoutTenant(
                () -> webhookMapper.selectById(claimedLog.getWebhookId())
        );
        if (webhook == null || !OpenWebhookStatusEnum.ACTIVE.getCode().equals(
                OpenPlatformContextSupport.trimUpperToNull(webhook.getStatus()))) {
            // 端点已逻辑删除、停用或已触发熔断时终止重试，转入死信避免租约反复空转
            finishClaimedRetryAsDeadLetter(
                    claimedLog,
                    webhook != null ? webhook.getStatus() : "DELETED",
                    now
            );
            return;
        }

        int currentRetryCount = claimedLog.getRetryCount() != null ? claimedLog.getRetryCount() : 0;
        int nextRetryCount = currentRetryCount + 1;
        int maxRetries = claimedLog.getMaxRetries() != null
                ? claimedLog.getMaxRetries()
                : properties.getWebhook().getMaxRetries();
        int attempt = nextRetryCount + 1;
        int maxAttempts = Math.max(attempt, maxRetries + 1);

        WebhookEndpoint endpoint = OpenWebhookSupport.buildWebhookEndpoint(webhook, now);
        WebhookDeliveryRequest request = WebhookDeliveryRequest.builder()
                .endpoint(endpoint)
                .rawPayload(claimedLog.getPayloadJson())
                .eventId(claimedLog.getEventId())
                .eventType(claimedLog.getEventType())
                .tenantId(String.valueOf(webhook.getTenantId()))
                .attempt(attempt)
                .maxAttempts(maxAttempts)
                .readTimeout(endpoint.getReadTimeout())
                .build();

        WebhookDeliveryResult result = executeDeliverySafely(request, webhook.getTargetUrl());
        LocalDateTime finishTime = now();

        String nextStatus;
        LocalDateTime nextRetryTime = null;
        if (result.isSuccess()) {
            nextStatus = OpenWebhookDeliveryStatusEnum.SUCCESS.getCode();
            recordFormalSuccess(webhook, finishTime);
        } else {
            handleFormalFailureCircuitBreaker(webhook, finishTime);
            if (!isNonRetryableFailure(result) && nextRetryCount < maxRetries) {
                nextStatus = OpenWebhookDeliveryStatusEnum.PENDING_RETRY.getCode();
                nextRetryTime = computeNextRetryTime(attempt, result);
            } else {
                nextStatus = OpenWebhookDeliveryStatusEnum.DEAD_LETTER.getCode();
            }
        }

        String resolvedIp = OpenPlatformContextSupport.truncate(result.getResolvedIp(), MAX_RESOLVED_IP_LENGTH);
        String snippet = OpenPlatformContextSupport.truncate(result.getResponseBodySnippet(), MAX_RESPONSE_SNIPPET_LENGTH);
        String errorMsg = OpenPlatformContextSupport.truncate(result.getErrorMessage(), MAX_ERROR_MESSAGE_LENGTH);
        String maskedUrl = OpenWebhookSupport.maskTargetUrl(webhook.getTargetUrl());
        long durationMs = extractDurationMs(result);
        String categoryCode = formatFailureCategory(result.getFailureCategory());

        LocalDateTime finalNextRetryTime = nextRetryTime;
        TenantContextHolder.runWithoutTenant(() -> webhookLogMapper.update(
                null,
                Wrappers.<ExtOpenWebhookLog>lambdaUpdate()
                        .set(ExtOpenWebhookLog::getTargetUrlMasked, maskedUrl)
                        .set(ExtOpenWebhookLog::getDeliveryStatus, nextStatus)
                        .set(ExtOpenWebhookLog::getFailureCategory, categoryCode)
                        .set(ExtOpenWebhookLog::getHttpStatus, result.getHttpStatus())
                        .set(ExtOpenWebhookLog::getResolvedIp, resolvedIp)
                        .set(ExtOpenWebhookLog::getResponseSnippet, snippet)
                        .set(ExtOpenWebhookLog::getErrorMessage, errorMsg)
                        .set(ExtOpenWebhookLog::getDurationMs, durationMs)
                        .set(ExtOpenWebhookLog::getRetryCount, nextRetryCount)
                        .set(ExtOpenWebhookLog::getNextRetryTime, finalNextRetryTime)
                        .set(ExtOpenWebhookLog::getLockUntil, null)
                        .set(ExtOpenWebhookLog::getUpdateTime, finishTime)
                        .eq(ExtOpenWebhookLog::getId, claimedLog.getId())
        ));
    }

    /**
     * 对当前租户下非 {@code SUCCESS} 且非 {@code RETRYING} 的正式投递记录执行不可变重放：
     * 严格复用原 {@code eventId} 与原 {@code payloadJson}，按最新端点配置与密钥投递，并追加新台账行。
     *
     * @param logId 待重放历史投递台账主键
     * @return 新建重放台账详情视图
     */
    public OpenWebhookLogVO replayLog(Long logId) {
        Long tenantId = OpenPlatformContextSupport.requireEffectiveTenantId(tenantPropertiesProvider.getIfAvailable());
        if (logId == null || logId <= 0L) {
            throw new BusinessException(ExtOpenPlatformResultCode.OPEN_WEBHOOK_NOT_FOUND, "Webhook 投递记录不存在");
        }
        ExtOpenWebhookLog origin = TenantContextHolder.runWithTenant(tenantId, () -> webhookLogMapper.selectOne(
                Wrappers.<ExtOpenWebhookLog>lambdaQuery()
                        .eq(ExtOpenWebhookLog::getTenantId, tenantId)
                        .eq(ExtOpenWebhookLog::getId, logId)
        ));
        if (origin == null) {
            throw new BusinessException(ExtOpenPlatformResultCode.OPEN_WEBHOOK_NOT_FOUND, "Webhook 投递记录不存在");
        }

        String originStatus = OpenPlatformContextSupport.trimUpperToNull(origin.getDeliveryStatus());
        if (Objects.equals(origin.getIsTest(), 1)
                || OpenWebhookDeliveryStatusEnum.SUCCESS.getCode().equals(originStatus)
                || OpenWebhookDeliveryStatusEnum.RETRYING.getCode().equals(originStatus)) {
            throw new BusinessException(ExtOpenPlatformResultCode.OPEN_WEBHOOK_LOG_NOT_REPLAYABLE);
        }

        ExtOpenWebhook webhook = TenantContextHolder.runWithTenant(tenantId, () -> webhookMapper.selectOne(
                Wrappers.<ExtOpenWebhook>lambdaQuery()
                        .eq(ExtOpenWebhook::getTenantId, tenantId)
                        .eq(ExtOpenWebhook::getId, origin.getWebhookId())
        ));
        if (webhook == null) {
            throw new BusinessException(ExtOpenPlatformResultCode.OPEN_WEBHOOK_NOT_FOUND, "关联 Webhook 订阅端点不存在或已删除");
        }
        String hookStatus = OpenPlatformContextSupport.trimUpperToNull(webhook.getStatus());
        if (OpenWebhookStatusEnum.CIRCUIT_OPEN.getCode().equals(hookStatus)) {
            throw new BusinessException(ExtOpenPlatformResultCode.OPEN_WEBHOOK_CIRCUIT_OPEN);
        }
        if (OpenWebhookStatusEnum.DISABLED.getCode().equals(hookStatus)) {
            throw new BusinessException(ExtOpenPlatformResultCode.OPEN_WEBHOOK_NOT_FOUND, "关联 Webhook 订阅端点已停用，无法重放");
        }

        LocalDateTime now = now();
        WebhookEndpoint endpoint = OpenWebhookSupport.buildWebhookEndpoint(webhook, now);
        WebhookDeliveryRequest request = WebhookDeliveryRequest.builder()
                .endpoint(endpoint)
                .rawPayload(origin.getPayloadJson())
                .eventId(origin.getEventId())
                .eventType(origin.getEventType())
                .tenantId(String.valueOf(tenantId))
                .attempt(1)
                .maxAttempts(1)
                .readTimeout(endpoint.getReadTimeout())
                .build();

        WebhookDeliveryResult result = executeDeliverySafely(request, webhook.getTargetUrl());
        LocalDateTime finishTime = now();
        String deliveryStatus;
        if (result.isSuccess()) {
            deliveryStatus = OpenWebhookDeliveryStatusEnum.SUCCESS.getCode();
            recordFormalSuccess(webhook, finishTime);
        } else {
            deliveryStatus = OpenWebhookDeliveryStatusEnum.DEAD_LETTER.getCode();
            handleFormalFailureCircuitBreaker(webhook, finishTime);
        }

        ExtOpenWebhookLog replayEntity = buildNewLogEntity(
                webhook,
                origin.getEventId(),
                origin.getEventType(),
                origin.getPayloadJson(),
                result,
                deliveryStatus,
                0,
                0,
                null,
                0,
                origin.getId(),
                MDC.get("traceId"),
                finishTime
        );
        TenantContextHolder.runWithTenant(tenantId, () -> webhookLogMapper.insert(replayEntity));
        return toLogVO(replayEntity);
    }

    /**
     * 分页检索当前工作租户下的出站 Webhook 投递日志。
     *
     * @param query 分页与筛选参数
     * @return 投递日志分页结果
     */
    public PageResult<OpenWebhookLogVO> pageWebhookLogs(OpenWebhookLogPageQuery query) {
        Long tenantId = OpenPlatformContextSupport.requireEffectiveTenantId(tenantPropertiesProvider.getIfAvailable());
        OpenWebhookLogPageQuery safeQuery = query != null ? query : new OpenWebhookLogPageQuery();
        OpenPlatformContextSupport.assertValidTimeRange(safeQuery.getBeginTime(), safeQuery.getEndTime());

        Page<ExtOpenWebhookLog> pageRequest = PageUtil.toPage(
                safeQuery, ExtOpenWebhookLog.class, true, OpenPlatformContextSupport.DEFAULT_MAX_PAGE_SIZE
        );
        String eventType = OpenPlatformContextSupport.trimToNull(safeQuery.getEventType());
        String deliveryStatus = OpenPlatformContextSupport.trimUpperToNull(safeQuery.getDeliveryStatus());

        LambdaQueryWrapper<ExtOpenWebhookLog> wrapper = Wrappers.<ExtOpenWebhookLog>lambdaQuery()
                .eq(ExtOpenWebhookLog::getTenantId, tenantId)
                .eq(safeQuery.getWebhookId() != null, ExtOpenWebhookLog::getWebhookId, safeQuery.getWebhookId())
                .eq(eventType != null, ExtOpenWebhookLog::getEventType, eventType)
                .eq(deliveryStatus != null, ExtOpenWebhookLog::getDeliveryStatus, deliveryStatus)
                .eq(safeQuery.getIsTest() != null, ExtOpenWebhookLog::getIsTest, safeQuery.getIsTest())
                .ge(safeQuery.getBeginTime() != null, ExtOpenWebhookLog::getCreateTime, safeQuery.getBeginTime())
                .le(safeQuery.getEndTime() != null, ExtOpenWebhookLog::getCreateTime, safeQuery.getEndTime());
        OpenPlatformContextSupport.applyContainsLike(wrapper, ExtOpenWebhookLog::getEventId, safeQuery.getEventId());
        if (CollectionUtils.isEmpty(pageRequest.orders())) {
            wrapper.orderByDesc(ExtOpenWebhookLog::getCreateTime).orderByDesc(ExtOpenWebhookLog::getId);
        }

        Page<ExtOpenWebhookLog> page = TenantContextHolder.runWithTenant(
                tenantId,
                () -> webhookLogMapper.selectPage(pageRequest, wrapper)
        );
        return OpenPlatformContextSupport.toPageResult(page, OpenWebhookDeliveryService::toLogVO);
    }

    /**
     * 查询当前工作租户下的单条出站 Webhook 投递台账详情。
     *
     * @param logId 投递台账主键
     * @return 投递日志详情视图
     */
    public OpenWebhookLogVO getWebhookLogDetail(Long logId) {
        Long tenantId = OpenPlatformContextSupport.requireEffectiveTenantId(tenantPropertiesProvider.getIfAvailable());
        if (logId == null || logId <= 0L) {
            throw new BusinessException(ExtOpenPlatformResultCode.OPEN_WEBHOOK_NOT_FOUND, "Webhook 投递记录不存在");
        }
        ExtOpenWebhookLog entity = TenantContextHolder.runWithTenant(tenantId, () -> webhookLogMapper.selectOne(
                Wrappers.<ExtOpenWebhookLog>lambdaQuery()
                        .eq(ExtOpenWebhookLog::getTenantId, tenantId)
                        .eq(ExtOpenWebhookLog::getId, logId)
        ));
        if (entity == null) {
            throw new BusinessException(ExtOpenPlatformResultCode.OPEN_WEBHOOK_NOT_FOUND, "Webhook 投递记录不存在");
        }
        return toLogVO(entity);
    }

    private void deliverFormalFirstAttempt(
            ExtOpenWebhook webhook,
            String eventId,
            String eventType,
            byte[] rawBytes,
            String payloadJson,
            String traceId
    ) {
        LocalDateTime attemptStart = now();
        int maxRetries = webhook.getMaxRetries() != null
                ? Math.max(0, Math.min(5, webhook.getMaxRetries()))
                : properties.getWebhook().getMaxRetries();
        WebhookEndpoint endpoint = OpenWebhookSupport.buildWebhookEndpoint(webhook, attemptStart);
        WebhookDeliveryRequest request = WebhookDeliveryRequest.builder()
                .endpoint(endpoint)
                .rawPayload(rawBytes)
                .eventId(eventId)
                .eventType(eventType)
                .tenantId(String.valueOf(webhook.getTenantId()))
                .attempt(1)
                .maxAttempts(maxRetries + 1)
                .readTimeout(endpoint.getReadTimeout())
                .build();

        WebhookDeliveryResult result = executeDeliverySafely(request, webhook.getTargetUrl());
        LocalDateTime finishTime = now();

        String deliveryStatus;
        LocalDateTime nextRetryTime = null;
        if (result.isSuccess()) {
            deliveryStatus = OpenWebhookDeliveryStatusEnum.SUCCESS.getCode();
            recordFormalSuccess(webhook, finishTime);
        } else {
            handleFormalFailureCircuitBreaker(webhook, finishTime);
            if (!isNonRetryableFailure(result) && maxRetries > 0) {
                deliveryStatus = OpenWebhookDeliveryStatusEnum.PENDING_RETRY.getCode();
                nextRetryTime = computeNextRetryTime(1, result);
            } else {
                deliveryStatus = OpenWebhookDeliveryStatusEnum.DEAD_LETTER.getCode();
            }
        }

        ExtOpenWebhookLog logEntity = buildNewLogEntity(
                webhook, eventId, eventType, payloadJson, result, deliveryStatus, 0, maxRetries, nextRetryTime, 0, null, traceId, finishTime
        );
        TenantContextHolder.runWithoutTenant(() -> webhookLogMapper.insert(logEntity));
    }

    private void finishClaimedRetryAsDeadLetter(
            ExtOpenWebhookLog claimedLog,
            String reasonState,
            LocalDateTime now
    ) {
        String reason = OpenPlatformContextSupport.truncate(
                "目标订阅端点当前状态为 " + reasonState + "，停止后台自动退避重试",
                MAX_ERROR_MESSAGE_LENGTH
        );
        TenantContextHolder.runWithoutTenant(() -> webhookLogMapper.update(
                null,
                Wrappers.<ExtOpenWebhookLog>lambdaUpdate()
                        .set(ExtOpenWebhookLog::getDeliveryStatus, OpenWebhookDeliveryStatusEnum.DEAD_LETTER.getCode())
                        .set(ExtOpenWebhookLog::getErrorMessage, reason)
                        .set(ExtOpenWebhookLog::getNextRetryTime, null)
                        .set(ExtOpenWebhookLog::getLockUntil, null)
                        .set(ExtOpenWebhookLog::getUpdateTime, now)
                        .eq(ExtOpenWebhookLog::getId, claimedLog.getId())
        ));
    }

    private void recordCircuitOpenSkipped(ExtOpenWebhook webhook) {
        LocalDateTime now = now();
        TenantContextHolder.runWithoutTenant(() -> webhookMapper.incrementSkippedCount(webhook.getId(), now));
    }

    private void recordFormalSuccess(ExtOpenWebhook webhook, LocalDateTime now) {
        TenantContextHolder.runWithoutTenant(() -> webhookMapper.recordFormalDeliverySuccess(webhook.getId(), now));
    }

    private void handleFormalFailureCircuitBreaker(ExtOpenWebhook webhook, LocalDateTime now) {
        int threshold = Math.max(1, properties.getWebhook().getCircuitBreakerThreshold());
        int tripped = TenantContextHolder.runWithoutTenant(() -> {
            webhookMapper.incrementConsecutiveFailures(webhook.getId(), now);
            return webhookMapper.tripCircuitBreakerIfThresholdReached(webhook.getId(), threshold, now);
        });
        if (tripped > 0) {
            log.warn("出站 Webhook 端点连续失败达到阈值，自动开启 CIRCUIT_OPEN 熔断: webhookId={}, tenantId={}, threshold={}",
                    webhook.getId(), webhook.getTenantId(), threshold);
            cacheService.evictLocalAndBroadcast(
                    OpenPlatformCacheService.EVICT_KIND_WEBHOOK,
                    String.valueOf(webhook.getTenantId())
            );
        }
    }

    private void submitAsyncDispatch(
            long tenantId,
            String eventId,
            String eventType,
            Object data,
            String traceId
    ) {
        Runnable task = () -> {
            try {
                dispatchEventNow(tenantId, eventId, eventType, data, traceId);
            } catch (Exception ex) {
                log.warn("异步处理出站 Webhook 事件异常: tenantId={}, eventId={}, eventType={}, error={}",
                        tenantId, eventId, eventType, ex.getMessage());
            }
        };
        if (webhookExecutor != null) {
            try {
                webhookExecutor.execute(task);
                return;
            } catch (RuntimeException ex) {
                log.warn("提交出站 Webhook 异步投递任务失败，降级为当前线程执行: eventId={}, error={}",
                        eventId, ex.getMessage());
            }
        }
        task.run();
    }

    private boolean isTenantAvailableForOutbound(long tenantId) {
        if (tenantId == SolidConstants.PLATFORM_TENANT_ID) {
            return true;
        }
        RemoteTenantService remoteTenantService = remoteTenantServiceProvider.getIfAvailable();
        if (remoteTenantService == null) {
            return true;
        }
        try {
            return remoteTenantService.isTenantAvailable(tenantId);
        } catch (Exception ex) {
            log.warn("检查出站 Webhook 所属租户可用性异常，谨慎跳过投递: tenantId={}, error={}",
                    tenantId, ex.getMessage());
            return false;
        }
    }

    private byte[] serializeEnvelope(String eventId, String eventType, long tenantId, Object data) {
        WebhookEventEnvelope<Object> envelope = WebhookEventEnvelope.builder()
                .eventId(eventId)
                .eventType(eventType)
                .timestamp(clock.instant())
                .tenantId(String.valueOf(tenantId))
                .apiVersion("v1")
                .data(data != null ? data : Map.of())
                .build();
        return webhookJsonSerializer.serializeToUtf8Bytes(envelope);
    }

    private WebhookDeliveryResult executeDeliverySafely(WebhookDeliveryRequest request, String rawTargetUrl) {
        try {
            return webhookTemplate.deliver(request);
        } catch (Exception ex) {
            log.warn("调用 WebhookTemplate 执行出站投递发生非预期异常: eventId={}, error={}",
                    request.getEventId(), ex.getMessage());
            return WebhookDeliveryResult.builder()
                    .eventId(request.getEventId())
                    .eventType(request.getEventType())
                    .tenantId(request.getTenantId())
                    .endpointId(request.getEndpoint() != null ? request.getEndpoint().getEndpointId() : null)
                    .maskedTargetUrl(OpenWebhookSupport.maskTargetUrl(rawTargetUrl))
                    .status(WebhookDeliveryStatus.DEAD_LETTERED)
                    .failureCategory(WebhookFailureCategory.SECURITY_BLOCKED)
                    .retryable(false)
                    .duration(Duration.ZERO)
                    .occurredAt(clock.instant())
                    .errorMessage(OpenPlatformContextSupport.truncate(ex.getMessage(), MAX_ERROR_MESSAGE_LENGTH))
                    .cause(ex)
                    .build();
        }
    }

    private LocalDateTime computeNextRetryTime(int attempt, WebhookDeliveryResult result) {
        Duration delay = result != null ? result.getNextRetryDelay() : null;
        if (delay == null || delay.isNegative() || delay.isZero()) {
            WebhookBackoffCalculator calculator = webhookTemplate.getBackoffCalculator();
            if (calculator != null) {
                String retryAfter = result != null
                        ? OpenPlatformContextSupport.truncate(result.getRetryAfterHeader(), MAX_RETRY_AFTER_PARSE_LENGTH)
                        : null;
                delay = calculator.calculateDelay(attempt, retryAfter);
            }
        }
        if (delay == null || delay.isNegative() || delay.isZero()) {
            delay = FALLBACK_RETRY_DELAY;
        }
        Instant nextInstant = clock.instant().plus(delay);
        return LocalDateTime.ofInstant(nextInstant, clock.getZone());
    }

    private ExtOpenWebhookLog buildNewLogEntity(
            ExtOpenWebhook webhook,
            String eventId,
            String eventType,
            String payloadJson,
            WebhookDeliveryResult result,
            String deliveryStatus,
            int retryCount,
            int maxRetries,
            LocalDateTime nextRetryTime,
            int isTest,
            Long replayFromLogId,
            String traceId,
            LocalDateTime now
    ) {
        ExtOpenWebhookLog entity = new ExtOpenWebhookLog();
        entity.setTenantId(webhook.getTenantId() != null ? webhook.getTenantId() : SolidConstants.PLATFORM_TENANT_ID);
        entity.setWebhookId(webhook.getId());
        entity.setEventId(eventId);
        entity.setEventType(eventType);
        entity.setTargetUrlMasked(OpenWebhookSupport.maskTargetUrl(webhook.getTargetUrl()));
        entity.setPayloadJson(payloadJson);
        entity.setDeliveryStatus(deliveryStatus);
        entity.setFailureCategory(formatFailureCategory(result.getFailureCategory()));
        entity.setHttpStatus(result.getHttpStatus());
        entity.setResolvedIp(OpenPlatformContextSupport.truncate(result.getResolvedIp(), MAX_RESOLVED_IP_LENGTH));
        entity.setResponseSnippet(OpenPlatformContextSupport.truncate(result.getResponseBodySnippet(), MAX_RESPONSE_SNIPPET_LENGTH));
        entity.setErrorMessage(OpenPlatformContextSupport.truncate(result.getErrorMessage(), MAX_ERROR_MESSAGE_LENGTH));
        entity.setDurationMs(extractDurationMs(result));
        entity.setRetryCount(retryCount);
        entity.setMaxRetries(maxRetries);
        entity.setNextRetryTime(nextRetryTime);
        entity.setLockUntil(null);
        entity.setIsTest(isTest);
        entity.setReplayFromLogId(replayFromLogId);
        entity.setTraceId(OpenPlatformContextSupport.truncate(OpenPlatformContextSupport.trimToNull(traceId), MAX_TRACE_ID_LENGTH));
        entity.setCreateTime(now);
        entity.setUpdateTime(now);
        return entity;
    }

    private static boolean matchesSubscribedEvent(ExtOpenWebhook webhook, String eventType) {
        List<String> subscribed = OpenPlatformContextSupport.parseStringListJson(webhook.getSubscribedEventsJson());
        return subscribed.contains(eventType);
    }

    private static boolean isNonRetryableFailure(WebhookDeliveryResult result) {
        if (result == null) {
            return true;
        }
        WebhookFailureCategory category = result.getFailureCategory();
        if (category == WebhookFailureCategory.SECURITY_BLOCKED
                || category == WebhookFailureCategory.REDIRECT_BLOCKED
                || category == WebhookFailureCategory.CLIENT_ERROR) {
            return true;
        }
        return !result.isRetryable();
    }

    private static String formatFailureCategory(WebhookFailureCategory category) {
        return category != null ? category.getCode() : WebhookFailureCategory.NONE.getCode();
    }

    private static long extractDurationMs(WebhookDeliveryResult result) {
        if (result == null || result.getDuration() == null) {
            return 0L;
        }
        return Math.max(0L, result.getDuration().toMillis());
    }

    private LocalDateTime now() {
        return LocalDateTime.now(clock);
    }

    private static String generateEventId() {
        return "evt_" + UUID.randomUUID().toString().replace("-", "");
    }

    /**
     * 将投递日志持久层实体映射为管理台详情视图。
     *
     * @param entity 投递日志实体
     * @return {@link OpenWebhookLogVO}
     */
    public static OpenWebhookLogVO toLogVO(ExtOpenWebhookLog entity) {
        if (entity == null) {
            return null;
        }
        return OpenWebhookLogVO.builder()
                .id(entity.getId())
                .tenantId(entity.getTenantId())
                .webhookId(entity.getWebhookId())
                .eventId(entity.getEventId())
                .eventType(entity.getEventType())
                .targetUrlMasked(entity.getTargetUrlMasked())
                .payloadJson(entity.getPayloadJson())
                .deliveryStatus(entity.getDeliveryStatus())
                .failureCategory(entity.getFailureCategory())
                .httpStatus(entity.getHttpStatus())
                .resolvedIp(entity.getResolvedIp())
                .responseSnippet(entity.getResponseSnippet())
                .errorMessage(entity.getErrorMessage())
                .durationMs(entity.getDurationMs())
                .retryCount(entity.getRetryCount())
                .maxRetries(entity.getMaxRetries())
                .nextRetryTime(entity.getNextRetryTime())
                .lockUntil(entity.getLockUntil())
                .isTest(entity.getIsTest())
                .replayFromLogId(entity.getReplayFromLogId())
                .traceId(entity.getTraceId())
                .createTime(entity.getCreateTime())
                .updateTime(entity.getUpdateTime())
                .build();
    }
}
