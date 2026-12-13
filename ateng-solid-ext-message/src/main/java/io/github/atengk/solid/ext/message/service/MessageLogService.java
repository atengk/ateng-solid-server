package io.github.atengk.solid.ext.message.service;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper;
import com.baomidou.mybatisplus.core.toolkit.IdWorker;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import io.github.atengk.boot.core.context.TenantContextHolder;
import io.github.atengk.boot.core.exception.BusinessException;
import io.github.atengk.boot.core.model.PageResult;
import io.github.atengk.boot.core.util.JsonUtil;
import io.github.atengk.solid.common.properties.SolidTenantProperties;
import io.github.atengk.solid.common.spi.message.MessageChannelType;
import io.github.atengk.solid.ext.message.entity.ExtMessageChannel;
import io.github.atengk.solid.ext.message.entity.ExtMessageLog;
import io.github.atengk.solid.ext.message.enums.ExtMessageResultCode;
import io.github.atengk.solid.ext.message.enums.MessageContentType;
import io.github.atengk.solid.ext.message.enums.MessageLogStatus;
import io.github.atengk.solid.ext.message.enums.MessageReceiverType;
import io.github.atengk.solid.ext.message.mapper.ExtMessageLogMapper;
import io.github.atengk.solid.ext.message.model.MessageChannelPublicConfig;
import io.github.atengk.solid.ext.message.model.MessageChannelSecretConfig;
import io.github.atengk.solid.ext.message.model.MessageResendPayload;
import io.github.atengk.solid.ext.message.properties.SolidExtMessageProperties;
import io.github.atengk.solid.ext.message.request.MessageLogPageQuery;
import io.github.atengk.solid.ext.message.support.MessageChannelCodec;
import io.github.atengk.solid.ext.message.support.MessageContextSupport;
import io.github.atengk.solid.ext.message.support.MessageDeliveryExecutor;
import io.github.atengk.solid.ext.message.support.MessageWebhookSecurityGuard;
import io.github.atengk.solid.ext.message.support.SmsChannelClient;
import io.github.atengk.solid.ext.message.vo.MessageLogDetailVO;
import io.github.atengk.solid.ext.message.vo.MessageLogPageItemVO;
import lombok.RequiredArgsConstructor;
import org.slf4j.MDC;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.util.CollectionUtils;
import org.springframework.util.StringUtils;

import java.time.Clock;
import java.time.LocalDateTime;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

/**
 * 消息发送台账分页检索、详情审计与根行 CAS 不可变重发核心服务（零密文出库，最大 3 次防重并发重发）。
 *
 * @author Ateng
 * @since 2026-12-13
 */
@RequiredArgsConstructor
public class MessageLogService {

    private final ExtMessageLogMapper extMessageLogMapper;
    private final MessageChannelCodec channelCodec;
    private final MessageWebhookSecurityGuard webhookSecurityGuard;
    private final MessageDeliveryExecutor deliveryExecutor;
    private final SolidExtMessageProperties properties;
    private final ObjectProvider<SolidTenantProperties> tenantPropertiesProvider;
    private final Clock clock;

    /**
     * 分页查询当前租户消息发送台账（自动计算所属重发链是否允许人工重发，绝对零密文字段暴露）。
     *
     * @param query 分页与多维筛选参数
     * @return 标准分页台账视图
     */
    public PageResult<MessageLogPageItemVO> pageLogs(MessageLogPageQuery query) {
        Long tenantId = requireEffectiveTenantId();
        MessageLogPageQuery safeQuery = query != null ? query : new MessageLogPageQuery();
        long current = Math.max(1L, safeQuery.getCurrent());
        long size = Math.min(100L, Math.max(1L, safeQuery.getSize()));

        LambdaQueryWrapper<ExtMessageLog> wrapper = new LambdaQueryWrapper<>();
        wrapper.eq(ExtMessageLog::getTenantId, tenantId);
        MessageContextSupport.applyContainsLike(wrapper, ExtMessageLog::getBatchId, safeQuery.getBatchId());
        MessageContextSupport.applyContainsLike(wrapper, ExtMessageLog::getChannelCode, safeQuery.getChannelCode());
        MessageContextSupport.applyContainsLike(wrapper, ExtMessageLog::getTemplateCode, safeQuery.getTemplateCode());

        String channelType = MessageContextSupport.trimToNull(safeQuery.getChannelType());
        if (channelType != null) {
            MessageChannelType parsed = MessageContextSupport.parseChannelTypeStrict(channelType);
            wrapper.eq(ExtMessageLog::getChannelType, parsed.name());
        }
        String status = MessageContextSupport.trimToNull(safeQuery.getStatus());
        if (status != null) {
            wrapper.eq(ExtMessageLog::getStatus, status.toUpperCase());
        }
        if (safeQuery.getIsTest() != null) {
            wrapper.eq(ExtMessageLog::getIsTest, safeQuery.getIsTest());
        }
        String bizType = MessageContextSupport.trimToNull(safeQuery.getBizType());
        if (bizType != null) {
            wrapper.eq(ExtMessageLog::getBizType, bizType);
        }
        if (safeQuery.getBeginTime() != null) {
            wrapper.ge(ExtMessageLog::getCreateTime, safeQuery.getBeginTime());
        }
        if (safeQuery.getEndTime() != null) {
            wrapper.le(ExtMessageLog::getCreateTime, safeQuery.getEndTime());
        }

        wrapper.orderByDesc(ExtMessageLog::getCreateTime)
                .orderByDesc(ExtMessageLog::getId);

        Page<ExtMessageLog> page = extMessageLogMapper.selectPage(new Page<>(current, size), wrapper);
        if (CollectionUtils.isEmpty(page.getRecords())) {
            return PageResult.empty(current, size);
        }

        Map<Long, ExtMessageLog> rootLogMap = batchLoadRootLogs(tenantId, page.getRecords());
        return MessageContextSupport.toPageResult(
                page,
                entity -> toPageItemVO(entity, rootLogMap.get(resolveRootId(entity)))
        );
    }

    /**
     * 查询单条发送台账详情（严格阻断跨租户访问且绝不出库密文接收人与重发载荷）。
     *
     * @param id 台账主键
     * @return 台账详情视图
     */
    public MessageLogDetailVO getLogDetail(Long id) {
        Long tenantId = requireEffectiveTenantId();
        ExtMessageLog entity = requireOwnedLog(tenantId, id);
        ExtMessageLog rootLog = resolveRootLog(tenantId, entity);
        return toDetailVO(entity, rootLog);
    }

    /**
     * 对指定失败台账发起不可变人工重发。
     * <p>
     * 全程遵循：检验 {@code isTest=0, status=FAILED, retryable=1} -> 按当前数据库最新启用态渠道重载凭据 ->
     * 对所属根记录执行原子 CAS {@code retry_count = retry_count + 1 WHERE retry_resolved = 0 AND retry_count < max} ->
     * 执行物理重新投递 -> 插入不可变子台账行（成功时闭环更新根记录 {@code retry_resolved = 1}）。
     * </p>
     *
     * @param id 待重发失败台账主键
     * @return 本次重发新生成的不可变子台账详情视图
     */
    public MessageLogDetailVO resendLog(Long id) {
        Long tenantId = requireEffectiveTenantId();
        ExtMessageLog targetLog = requireOwnedLog(tenantId, id);

        if (!Objects.equals(targetLog.getIsTest(), 0)
                || !MessageLogStatus.FAILED.name().equals(targetLog.getStatus())
                || !Objects.equals(targetLog.getRetryable(), 1)
                || !StringUtils.hasText(targetLog.getResendPayloadJson())
                || !StringUtils.hasText(targetLog.getReceiverEncrypted())) {
            throw new BusinessException(
                    ExtMessageResultCode.MESSAGE_LOG_RESEND_NOT_ALLOWED,
                    "仅允许对正式发送且具备可重发上下文的失败记录发起重发"
            );
        }

        MessageResendPayload payload = JsonUtil.parseObject(
                targetLog.getResendPayloadJson(), MessageResendPayload.class);
        if (payload == null || !StringUtils.hasText(payload.getChannelType())) {
            throw new BusinessException(
                    ExtMessageResultCode.MESSAGE_LOG_RESEND_NOT_ALLOWED,
                    "重发上下文已损坏或不完整，禁止重发"
            );
        }

        MessageChannelType channelType = MessageContextSupport.parseChannelTypeStrict(payload.getChannelType());
        MessageContentType contentType = MessageContentType.fromCode(payload.getContentType());
        if (contentType == null) {
            contentType = MessageContentType.TEXT;
        }
        MessageReceiverType receiverType = parseReceiverType(targetLog.getReceiverType());

        // 1. 强重载最新启用态渠道（确保渠道停用/删除立即拒绝，密钥轮换与 Webhook 篡改即时生效）
        ExtMessageChannel latestChannel = deliveryExecutor.loadLatestEnabledChannelForResend(
                tenantId,
                payload.getChannelTenantId() != null ? payload.getChannelTenantId() : targetLog.getChannelTenantId(),
                payload.getChannelId() != null ? payload.getChannelId() : targetLog.getChannelId(),
                StringUtils.hasText(payload.getChannelCode()) ? payload.getChannelCode() : targetLog.getChannelCode(),
                channelType
        );
        long resolvedTemplateTenantId = payload.getTemplateTenantId() != null
                ? payload.getTemplateTenantId()
                : tenantId;
        deliveryExecutor.assertSmsTemplateChannelOwnership(
                channelType,
                resolvedTemplateTenantId,
                latestChannel.getTenantId()
        );

        MessageChannelPublicConfig latestPublicConfig = channelCodec.deserializePublicConfig(
                latestChannel.getPublicConfigJson());
        if (MessageContextSupport.isRobotChannel(channelType)) {
            MessageChannelSecretConfig latestSecret = channelCodec.deserializeSecretConfig(
                    latestChannel.getSecretConfigJson());
            webhookSecurityGuard.validateWebhookUrl(latestSecret.getWebhookUrl());
        }

        // 2. 针对根行执行原子 CAS 抢占重发额度（并发场景下严格保障上限次数且已闭环行绝不重复投递）
        long rootLogId = resolveRootId(targetLog);
        int maxAttempts = Math.max(1, properties.getMaxResendAttempts());
        LocalDateTime now = LocalDateTime.now(clock);

        int casUpdated = TenantContextHolder.runWithTenant(tenantId, () ->
                extMessageLogMapper.update(
                        null,
                        new LambdaUpdateWrapper<ExtMessageLog>()
                                .eq(ExtMessageLog::getId, rootLogId)
                                .eq(ExtMessageLog::getTenantId, tenantId)
                                .eq(ExtMessageLog::getStatus, MessageLogStatus.FAILED.name())
                                .eq(ExtMessageLog::getIsTest, 0)
                                .eq(ExtMessageLog::getRetryResolved, 0)
                                .lt(ExtMessageLog::getRetryCount, maxAttempts)
                                .setSql("retry_count = retry_count + 1")
                                .set(ExtMessageLog::getUpdateTime, now)
                )
        );
        if (casUpdated == 0) {
            throw new BusinessException(
                    ExtMessageResultCode.MESSAGE_LOG_RESEND_NOT_ALLOWED,
                    "当前失败记录所属重发链已成功闭环或达到 " + maxAttempts + " 次重发上限"
            );
        }

        // 3. 核检 SMS 单日预算（若预算熔断，同样落一条 FAILED 子台账保留审计链，再向外抛出 118019）
        String rawReceiver = MessageContextSupport.isRobotChannel(channelType)
                ? MessageContextSupport.buildLogicalChannelName(latestChannel.getTenantId(), latestChannel.getChannelCode())
                : targetLog.getReceiverEncrypted();
        long childLogId = IdWorker.getId();
        String batchId = "resend-" + childLogId;
        String operator = MessageContextSupport.currentOperatorUsername();
        String traceId = MessageContextSupport.trimToNull(MDC.get("traceId"));
        String updatedPayloadJson = buildUpdatedResendPayloadJson(payload, latestChannel);

        long startNanos = System.nanoTime();
        SmsChannelClient.ChannelDeliveryOutcome outcome;
        BusinessException budgetException = null;
        try {
            if (channelType == MessageChannelType.SMS) {
                deliveryExecutor.checkSmsBudgetIfNeeded(
                        channelType, tenantId, latestChannel.getChannelCode(), 1L, latestPublicConfig);
            }
            outcome = deliveryExecutor.deliverSingleTarget(
                    latestChannel,
                    channelType,
                    contentType,
                    rawReceiver,
                    payload.getProviderTemplateId(),
                    payload.getRenderedSubject(),
                    payload.getRenderedContent(),
                    payload.getRenderedCard(),
                    payload.getSmsParamOrder(),
                    payload.getVariables(),
                    payload.getMentionMobiles(),
                    payload.getMentionUserIds(),
                    payload.isMentionAll()
            );
        } catch (BusinessException ex) {
            if (Objects.equals(ex.getCode(), ExtMessageResultCode.MESSAGE_DAILY_QUOTA_EXCEEDED.getCode())) {
                budgetException = ex;
                outcome = new SmsChannelClient.ChannelDeliveryOutcome(
                        false, null, String.valueOf(ex.getCode()), ex.getMessage());
            } else {
                throw ex;
            }
        }
        long durationMs = Math.max(0L, (System.nanoTime() - startNanos) / 1_000_000L);

        // 4. 插入不可变重发子台账行（绝不覆写原失败行）
        ExtMessageLog childLog = deliveryExecutor.insertSingleLog(
                childLogId,
                tenantId,
                batchId,
                rootLogId,
                targetLog.getId(),
                latestChannel,
                channelType,
                payload.getTemplateId() != null ? payload.getTemplateId() : targetLog.getTemplateId(),
                StringUtils.hasText(payload.getTemplateCode()) ? payload.getTemplateCode() : targetLog.getTemplateCode(),
                receiverType,
                targetLog.getReceiverUserId(),
                targetLog.getReceiverMasked(),
                rawReceiver,
                payload.getRenderedSubject(),
                payload.getRenderedContent(),
                updatedPayloadJson,
                outcome,
                durationMs,
                false,
                true,
                payload.getBizType() != null ? payload.getBizType() : targetLog.getBizType(),
                payload.getBizId() != null ? payload.getBizId() : targetLog.getBizId(),
                traceId,
                operator,
                now
        );

        // 5. 若重发成功，标记根行 retry_resolved = 1 并抹除暂存密文，正式闭环整条重发链
        if (outcome != null && outcome.success()) {
            LocalDateTime resolvedTime = LocalDateTime.now(clock);
            TenantContextHolder.runWithTenant(tenantId, () -> {
                extMessageLogMapper.update(
                        null,
                        new LambdaUpdateWrapper<ExtMessageLog>()
                                .eq(ExtMessageLog::getId, rootLogId)
                                .eq(ExtMessageLog::getTenantId, tenantId)
                                .set(ExtMessageLog::getRetryResolved, 1)
                                .set(ExtMessageLog::getReceiverEncrypted, null)
                                .set(ExtMessageLog::getResendPayloadJson, null)
                                .set(ExtMessageLog::getUpdateTime, resolvedTime)
                );
                if (!Objects.equals(targetLog.getId(), rootLogId)) {
                    extMessageLogMapper.update(
                            null,
                            new LambdaUpdateWrapper<ExtMessageLog>()
                                    .eq(ExtMessageLog::getRootLogId, rootLogId)
                                    .eq(ExtMessageLog::getTenantId, tenantId)
                                    .ne(ExtMessageLog::getId, rootLogId)
                                    .set(ExtMessageLog::getReceiverEncrypted, null)
                                    .set(ExtMessageLog::getResendPayloadJson, null)
                                    .set(ExtMessageLog::getUpdateTime, resolvedTime)
                    );
                }
            });
        }

        if (budgetException != null) {
            throw budgetException;
        }

        ExtMessageLog latestRootLog = resolveRootLog(tenantId, childLog);
        return toDetailVO(childLog, latestRootLog);
    }

    private String buildUpdatedResendPayloadJson(MessageResendPayload original, ExtMessageChannel latestChannel) {
        MessageResendPayload updated = MessageResendPayload.builder()
                .channelType(original.getChannelType())
                .channelId(latestChannel.getId())
                .channelCode(latestChannel.getChannelCode())
                .channelTenantId(latestChannel.getTenantId())
                .templateId(original.getTemplateId())
                .templateTenantId(original.getTemplateTenantId())
                .templateCode(original.getTemplateCode())
                .contentType(original.getContentType())
                .providerTemplateId(original.getProviderTemplateId())
                .renderedSubject(original.getRenderedSubject())
                .renderedContent(original.getRenderedContent())
                .renderedCard(original.getRenderedCard())
                .smsParamOrder(original.getSmsParamOrder())
                .variables(original.getVariables())
                .mentionMobiles(original.getMentionMobiles())
                .mentionUserIds(original.getMentionUserIds())
                .mentionAll(original.isMentionAll())
                .bizType(original.getBizType())
                .bizId(original.getBizId())
                .build();
        return deliveryExecutor.serializeResendPayloadIfWithinLimit(updated);
    }

    private Long requireEffectiveTenantId() {
        return MessageContextSupport.requireEffectiveTenantId(tenantPropertiesProvider.getIfAvailable());
    }

    private ExtMessageLog requireOwnedLog(Long tenantId, Long id) {
        if (id == null) {
            throw new BusinessException(ExtMessageResultCode.MESSAGE_LOG_NOT_FOUND);
        }
        ExtMessageLog entity = extMessageLogMapper.selectOne(
                new LambdaQueryWrapper<ExtMessageLog>()
                        .eq(ExtMessageLog::getTenantId, tenantId)
                        .eq(ExtMessageLog::getId, id)
        );
        if (entity == null) {
            throw new BusinessException(ExtMessageResultCode.MESSAGE_LOG_NOT_FOUND);
        }
        return entity;
    }

    private Map<Long, ExtMessageLog> batchLoadRootLogs(Long tenantId, List<ExtMessageLog> records) {
        Set<Long> rootIds = new LinkedHashSet<>(records.size());
        Map<Long, ExtMessageLog> result = new LinkedHashMap<>(records.size());
        for (ExtMessageLog record : records) {
            long rootId = resolveRootId(record);
            if (Objects.equals(record.getId(), rootId)) {
                result.put(rootId, record);
            } else {
                rootIds.add(rootId);
            }
        }
        rootIds.removeAll(result.keySet());
        if (!rootIds.isEmpty()) {
            List<ExtMessageLog> roots = extMessageLogMapper.selectList(
                    new LambdaQueryWrapper<ExtMessageLog>()
                            .eq(ExtMessageLog::getTenantId, tenantId)
                            .in(ExtMessageLog::getId, rootIds)
            );
            if (roots != null) {
                for (ExtMessageLog root : roots) {
                    if (root != null && root.getId() != null) {
                        result.put(root.getId(), root);
                    }
                }
            }
        }
        return result;
    }

    private ExtMessageLog resolveRootLog(Long tenantId, ExtMessageLog entity) {
        long rootId = resolveRootId(entity);
        if (Objects.equals(entity.getId(), rootId)) {
            return entity;
        }
        return extMessageLogMapper.selectOne(
                new LambdaQueryWrapper<ExtMessageLog>()
                        .eq(ExtMessageLog::getTenantId, tenantId)
                        .eq(ExtMessageLog::getId, rootId)
        );
    }

    private static long resolveRootId(ExtMessageLog entity) {
        return entity.getRootLogId() != null ? entity.getRootLogId() : entity.getId();
    }

    private boolean computeCanResend(ExtMessageLog entity, ExtMessageLog rootLog) {
        if (entity == null || rootLog == null) {
            return false;
        }
        int maxAttempts = Math.max(1, properties.getMaxResendAttempts());
        int chainRetryCount = rootLog.getRetryCount() != null ? rootLog.getRetryCount() : 0;
        return Objects.equals(entity.getIsTest(), 0)
                && MessageLogStatus.FAILED.name().equals(entity.getStatus())
                && Objects.equals(entity.getRetryable(), 1)
                && StringUtils.hasText(entity.getResendPayloadJson())
                && StringUtils.hasText(entity.getReceiverEncrypted())
                && MessageLogStatus.FAILED.name().equals(rootLog.getStatus())
                && Objects.equals(rootLog.getIsTest(), 0)
                && Objects.equals(rootLog.getRetryResolved(), 0)
                && chainRetryCount < maxAttempts;
    }

    private MessageLogPageItemVO toPageItemVO(ExtMessageLog entity, ExtMessageLog rootLog) {
        ExtMessageLog effectiveRoot = rootLog != null ? rootLog : entity;
        MessageLogPageItemVO vo = new MessageLogPageItemVO();
        vo.setId(entity.getId());
        vo.setTenantId(entity.getTenantId());
        vo.setBatchId(entity.getBatchId());
        vo.setRootLogId(entity.getRootLogId());
        vo.setRetryFromLogId(entity.getRetryFromLogId());
        vo.setChannelId(entity.getChannelId());
        vo.setChannelCode(entity.getChannelCode());
        vo.setChannelTenantId(entity.getChannelTenantId());
        vo.setChannelType(entity.getChannelType());
        vo.setTemplateId(entity.getTemplateId());
        vo.setTemplateCode(entity.getTemplateCode());
        vo.setReceiverType(entity.getReceiverType());
        vo.setReceiverUserId(entity.getReceiverUserId());
        vo.setReceiverMasked(entity.getReceiverMasked());
        vo.setRenderedSubject(entity.getRenderedSubject());
        vo.setStatus(entity.getStatus());
        vo.setErrorCode(entity.getErrorCode());
        vo.setErrorMessage(entity.getErrorMessage());
        vo.setProviderMsgId(entity.getProviderMsgId());
        vo.setDurationMs(entity.getDurationMs());
        vo.setIsTest(entity.getIsTest());
        vo.setRetryable(entity.getRetryable());
        vo.setRetryCount(effectiveRoot.getRetryCount());
        vo.setRetryResolved(effectiveRoot.getRetryResolved());
        vo.setCanResend(computeCanResend(entity, rootLog));
        vo.setBizType(entity.getBizType());
        vo.setBizId(entity.getBizId());
        vo.setTraceId(entity.getTraceId());
        vo.setCreateBy(entity.getCreateBy());
        vo.setCreateTime(entity.getCreateTime());
        return vo;
    }

    private MessageLogDetailVO toDetailVO(ExtMessageLog entity, ExtMessageLog rootLog) {
        ExtMessageLog effectiveRoot = rootLog != null ? rootLog : entity;
        MessageLogDetailVO vo = new MessageLogDetailVO();
        vo.setId(entity.getId());
        vo.setTenantId(entity.getTenantId());
        vo.setBatchId(entity.getBatchId());
        vo.setRootLogId(entity.getRootLogId());
        vo.setRetryFromLogId(entity.getRetryFromLogId());
        vo.setChannelId(entity.getChannelId());
        vo.setChannelCode(entity.getChannelCode());
        vo.setChannelTenantId(entity.getChannelTenantId());
        vo.setChannelType(entity.getChannelType());
        vo.setTemplateId(entity.getTemplateId());
        vo.setTemplateCode(entity.getTemplateCode());
        vo.setReceiverType(entity.getReceiverType());
        vo.setReceiverUserId(entity.getReceiverUserId());
        vo.setReceiverMasked(entity.getReceiverMasked());
        vo.setRenderedSubject(entity.getRenderedSubject());
        vo.setRenderedSnippet(entity.getRenderedSnippet());
        vo.setStatus(entity.getStatus());
        vo.setErrorCode(entity.getErrorCode());
        vo.setErrorMessage(entity.getErrorMessage());
        vo.setProviderMsgId(entity.getProviderMsgId());
        vo.setDurationMs(entity.getDurationMs());
        vo.setIsTest(entity.getIsTest());
        vo.setRetryable(entity.getRetryable());
        vo.setRetryCount(effectiveRoot.getRetryCount());
        vo.setRetryResolved(effectiveRoot.getRetryResolved());
        vo.setCanResend(computeCanResend(entity, rootLog));
        vo.setBizType(entity.getBizType());
        vo.setBizId(entity.getBizId());
        vo.setTraceId(entity.getTraceId());
        vo.setCreateBy(entity.getCreateBy());
        vo.setCreateTime(entity.getCreateTime());
        vo.setUpdateTime(entity.getUpdateTime());
        return vo;
    }

    private static MessageReceiverType parseReceiverType(String raw) {
        if (StringUtils.hasText(raw)) {
            for (MessageReceiverType item : MessageReceiverType.values()) {
                if (item.name().equalsIgnoreCase(raw.trim())) {
                    return item;
                }
            }
        }
        return MessageReceiverType.ROBOT;
    }
}
