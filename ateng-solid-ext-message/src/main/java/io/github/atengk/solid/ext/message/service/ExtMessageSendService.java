package io.github.atengk.solid.ext.message.service;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.toolkit.IdWorker;
import io.github.atengk.boot.core.context.TenantContextHolder;
import io.github.atengk.boot.core.exception.BusinessException;
import io.github.atengk.boot.core.util.AsyncUtil;
import io.github.atengk.boot.core.util.TransactionUtil;
import io.github.atengk.boot.core.util.ValidatorUtil;
import io.github.atengk.solid.common.constant.SolidConstants;
import io.github.atengk.solid.common.properties.SolidTenantProperties;
import io.github.atengk.solid.common.spi.message.MessageChannelType;
import io.github.atengk.solid.common.spi.message.MessageSendCommand;
import io.github.atengk.solid.common.spi.message.MessageSendItemResult;
import io.github.atengk.solid.common.spi.message.MessageSendResult;
import io.github.atengk.solid.common.spi.message.MessageSendService;
import io.github.atengk.solid.common.spi.message.MessageSendStatus;
import io.github.atengk.solid.ext.message.entity.ExtMessageChannel;
import io.github.atengk.solid.ext.message.entity.ExtMessageLog;
import io.github.atengk.solid.ext.message.entity.ExtMessageTemplate;
import io.github.atengk.solid.ext.message.enums.ExtMessageResultCode;
import io.github.atengk.solid.ext.message.enums.MessageContentType;
import io.github.atengk.solid.ext.message.enums.MessageReceiverType;
import io.github.atengk.solid.ext.message.mapper.ExtMessageChannelMapper;
import io.github.atengk.solid.ext.message.mapper.ExtMessageTemplateMapper;
import io.github.atengk.solid.ext.message.model.MessageCardConfig;
import io.github.atengk.solid.ext.message.model.MessageChannelPublicConfig;
import io.github.atengk.solid.ext.message.model.MessageChannelSecretConfig;
import io.github.atengk.solid.ext.message.model.MessageResendPayload;
import io.github.atengk.solid.ext.message.model.MessageTemplateVariableSchema;
import io.github.atengk.solid.ext.message.properties.SolidExtMessageProperties;
import io.github.atengk.solid.ext.message.request.MessageManualSendRequest;
import io.github.atengk.solid.ext.message.support.MessageChannelCodec;
import io.github.atengk.solid.ext.message.support.MessageContextSupport;
import io.github.atengk.solid.ext.message.support.MessageDeliveryExecutor;
import io.github.atengk.solid.ext.message.support.MessageTemplateRenderEngine;
import io.github.atengk.solid.ext.message.support.MessageWebhookSecurityGuard;
import io.github.atengk.solid.ext.message.support.SmsChannelClient;
import io.github.atengk.solid.system.api.dto.RecipientUserDTO;
import io.github.atengk.solid.system.api.dto.UserContactAddressDTO;
import io.github.atengk.solid.system.api.service.RemoteRecipientService;
import io.github.atengk.solid.system.api.service.RemoteUserService;
import lombok.RequiredArgsConstructor;
import org.slf4j.MDC;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.util.CollectionUtils;
import org.springframework.util.StringUtils;

import java.time.Clock;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.concurrent.CompletableFuture;

/**
 * 多通道消息中心核心发信引擎（实现 {@link MessageSendService}，并承接管理端手动发信与零 PII 选人检索）。
 *
 * @author Ateng
 * @since 2026-12-13
 */
@RequiredArgsConstructor
public class ExtMessageSendService implements MessageSendService {

    private static final int DEFAULT_RECIPIENT_LIMIT = 20;
    private static final int MAX_RECIPIENT_LIMIT = 50;

    private final ExtMessageChannelMapper channelMapper;
    private final ExtMessageTemplateMapper templateMapper;
    private final MessageChannelCodec channelCodec;
    private final MessageTemplateRenderEngine renderEngine;
    private final MessageWebhookSecurityGuard webhookSecurityGuard;
    private final MessageDeliveryExecutor deliveryExecutor;
    private final SolidExtMessageProperties properties;
    private final ObjectProvider<SolidTenantProperties> tenantPropertiesProvider;
    private final ObjectProvider<RemoteRecipientService> remoteRecipientServiceProvider;
    private final ObjectProvider<RemoteUserService> remoteUserServiceProvider;
    private final Clock clock;

    /**
     * 同步发送外部消息并逐目标落库发送台账（覆写 Common 层 {@code NoopMessageSendService}）。
     *
     * @param command 编程式发信指令
     * @return 批次汇总与单目标投递结果明细
     */
    @Override
    public MessageSendResult send(MessageSendCommand command) {
        if (command == null) {
            throw new BusinessException(ExtMessageResultCode.MESSAGE_TEMPLATE_NOT_FOUND, "发信指令不能为空");
        }
        Long effectiveTenantId = command.tenantId() != null
                ? command.tenantId()
                : MessageContextSupport.requireEffectiveTenantId(tenantPropertiesProvider.getIfAvailable());

        return executeDispatch(
                effectiveTenantId,
                null,
                command.templateCode(),
                null,
                command.channelCode(),
                command.receivers(),
                command.userIds(),
                command.variables(),
                command.mentionMobiles(),
                command.mentionUserIds(),
                command.mentionAll(),
                false,
                command.bizType(),
                command.bizId()
        );
    }

    /**
     * 在受管异步线程池中派发消息并透传四维全链路上下文快照。
     *
     * @param command 编程式发信指令
     * @return 包含发送结果的异步 {@link CompletableFuture}
     */
    @Override
    public CompletableFuture<MessageSendResult> sendAsync(MessageSendCommand command) {
        return AsyncUtil.supply(() -> send(command));
    }

    /**
     * 若当前存在活跃事务则挂载物理提交后异步执行发送（回滚绝不触发）；否则就地异步调度。
     *
     * @param command 编程式发信指令
     */
    @Override
    public void sendAfterCommit(MessageSendCommand command) {
        TransactionUtil.executeAfterCommitAsync(() -> send(command));
    }

    /**
     * 管理台手动发信或试发（强制以当前操作员所属租户定界，测试模式强行禁 {@code @all} 并禁重发）。
     *
     * @param request 管理台手动发送请求
     * @return 批次汇总与单目标结果明细
     */
    public MessageSendResult manualSend(MessageManualSendRequest request) {
        if (request == null) {
            throw new BusinessException(ExtMessageResultCode.MESSAGE_TEMPLATE_NOT_FOUND, "发信请求不能为空");
        }
        Long effectiveTenantId = MessageContextSupport.requireEffectiveTenantId(
                tenantPropertiesProvider.getIfAvailable());
        boolean isTest = Boolean.TRUE.equals(request.getIsTest());
        boolean mentionAll = Boolean.TRUE.equals(request.getMentionAll());

        return executeDispatch(
                effectiveTenantId,
                request.getTemplateId(),
                request.getTemplateCode(),
                request.getChannelId(),
                request.getChannelCode(),
                request.getReceivers(),
                request.getUserIds(),
                request.getVariables(),
                request.getMentionMobiles(),
                request.getMentionUserIds(),
                mentionAll,
                isTest,
                request.getBizType(),
                request.getBizId()
        );
    }

    /**
     * 管理台发送页专用零 PII 内部收件人下拉搜索（严格委托 {@link RemoteRecipientService#listActiveUserOptions}）。
     *
     * @param keyword 账号或昵称模糊关键字（可空）
     * @param limit   返回上限（自动钳制至 {@code 1 ~ 50}，缺省 {@code 20}）
     * @return 仅含非敏感展示字段的用户选项列表；无匹配时保底返回空集合
     */
    public List<RecipientUserDTO> listRecipientUsers(String keyword, Integer limit) {
        Long effectiveTenantId = MessageContextSupport.requireEffectiveTenantId(
                tenantPropertiesProvider.getIfAvailable());
        RemoteRecipientService recipientService = remoteRecipientServiceProvider != null
                ? remoteRecipientServiceProvider.getIfAvailable()
                : null;
        if (recipientService == null) {
            return Collections.emptyList();
        }
        int safeLimit = limit == null
                ? DEFAULT_RECIPIENT_LIMIT
                : Math.min(MAX_RECIPIENT_LIMIT, Math.max(1, limit));
        List<RecipientUserDTO> options = recipientService.listActiveUserOptions(
                effectiveTenantId, MessageContextSupport.trimToNull(keyword), safeLimit);
        return options != null ? options : Collections.emptyList();
    }

    private MessageSendResult executeDispatch(
            Long effectiveTenantId,
            Long templateId,
            String templateCode,
            Long channelId,
            String channelCode,
            List<String> rawReceivers,
            List<Long> rawUserIds,
            Map<String, String> rawVariables,
            List<String> mentionMobiles,
            List<String> mentionUserIds,
            boolean mentionAll,
            boolean isTest,
            String bizType,
            String bizId
    ) {
        // 1. 解析生效模板与适用通道类型（含租户优先与受控平台共享兜底）
        ExtMessageTemplate template = resolveTemplate(effectiveTenantId, templateId, templateCode);
        MessageChannelType channelType = MessageContextSupport.parseChannelTypeStrict(template.getChannelType());
        MessageContentType contentType = MessageContentType.fromCode(template.getContentType());
        if (contentType == null) {
            throw new BusinessException(
                    ExtMessageResultCode.MESSAGE_TEMPLATE_CONTENT_TYPE_INVALID,
                    "模板正文体裁非法: " + template.getContentType()
            );
        }

        // 2. 执行四级优先级渠道路由与 SMS 模板/渠道归属防盗用锁定
        ExtMessageChannel channel = resolveChannel(effectiveTenantId, template, channelType, channelId, channelCode);
        deliveryExecutor.assertSmsTemplateChannelOwnership(channelType, template.getTenantId(), channel.getTenantId());

        // 3. 群机器人 @all 权限与试发安全拦截
        if (mentionAll && (isTest || !Objects.equals(template.getAllowMentionAll(), 1))) {
            throw new BusinessException(
                    ExtMessageResultCode.MESSAGE_MENTION_ALL_FORBIDDEN,
                    isTest ? "测试发送模式禁止触发全员 @all 提醒" : "当前消息模板未授权允许 @all 全员提醒"
            );
        }

        // 4. 严格模式渲染主题、正文与卡片扩展配置（缺失变量或邮件 CRLF 注入立即抛 118014）
        List<MessageTemplateVariableSchema> schemaList = renderEngine.deserializeVariableSchema(
                template.getVariableSchemaJson());
        MessageCardConfig cardConfig = renderEngine.deserializeCardConfig(template.getCardConfigJson());
        Map<String, String> safeVariables = rawVariables != null ? rawVariables : Collections.emptyMap();
        MessageTemplateRenderEngine.RenderedPayload rendered = renderEngine.renderStrict(
                channelType,
                contentType,
                template.getTitleTemplate(),
                template.getContentTemplate(),
                cardConfig,
                schemaList,
                safeVariables
        );

        MessageChannelPublicConfig channelPublicConfig = channelCodec.deserializePublicConfig(
                channel.getPublicConfigJson());
        MessageChannelSecretConfig channelSecretConfig = channelCodec.deserializeSecretConfig(
                channel.getSecretConfigJson());

        // 5. 群机器人渠道在发信前强制二次复验 Webhook SSRF 守卫；随后合并校验并解析接收目标列表
        if (MessageContextSupport.isRobotChannel(channelType)) {
            webhookSecurityGuard.validateWebhookUrl(channelSecretConfig.getWebhookUrl());
        }

        List<DeliveryTarget> targets = resolveAndValidateTargets(
                effectiveTenantId, channel, channelType, rawReceivers, rawUserIds);

        // 6. 短信渠道按本批实际合法目标数执行单日成本预算硬熔断校验（始终记于发起租户名下）
        long validSmsTargets = targets.stream().filter(t -> t.validForDelivery()).count();
        if (channelType == MessageChannelType.SMS && validSmsTargets > 0L) {
            deliveryExecutor.checkSmsBudgetIfNeeded(
                    channelType, effectiveTenantId, channel.getChannelCode(), validSmsTargets, channelPublicConfig);
        }

        // 7. 构建不可变重发上下文快照 JSON（超限仅降级为不可重发，不阻断首发送）
        List<String> smsParamOrder = channelType == MessageChannelType.SMS
                ? renderEngine.extractSmsParamOrder(schemaList)
                : Collections.emptyList();
        String providerTemplateId = StringUtils.hasText(template.getProviderTemplateId())
                ? template.getProviderTemplateId().trim()
                : MessageContextSupport.trimToNull(channelPublicConfig.getDefaultTemplateId());
        List<String> normalizedMentionMobiles = normalizeStringList(mentionMobiles);
        List<String> normalizedMentionUserIds = normalizeStringList(mentionUserIds);

        MessageResendPayload resendPayload = MessageResendPayload.builder()
                .channelType(channelType.name())
                .channelId(channel.getId())
                .channelCode(channel.getChannelCode())
                .channelTenantId(channel.getTenantId())
                .templateId(template.getId())
                .templateTenantId(template.getTenantId())
                .templateCode(template.getTemplateCode())
                .contentType(contentType.name())
                .providerTemplateId(providerTemplateId)
                .renderedSubject(rendered.renderedSubject())
                .renderedContent(rendered.renderedContent())
                .renderedCard(rendered.renderedCard())
                .smsParamOrder(smsParamOrder.isEmpty() ? null : smsParamOrder)
                .variables(safeVariables.isEmpty() ? null : new LinkedHashMap<>(safeVariables))
                .mentionMobiles(normalizedMentionMobiles.isEmpty() ? null : normalizedMentionMobiles)
                .mentionUserIds(normalizedMentionUserIds.isEmpty() ? null : normalizedMentionUserIds)
                .mentionAll(mentionAll)
                .bizType(MessageContextSupport.trimToNull(bizType))
                .bizId(MessageContextSupport.trimToNull(bizId))
                .build();
        String resendPayloadJson = isTest
                ? null
                : deliveryExecutor.serializeResendPayloadIfWithinLimit(resendPayload);

        // 8. 逐目标执行物理投递并按单目标粒度写库 ext_message_log（部分无效用户与已成功目标互不阻断）
        String batchId = (isTest ? "test-" : "msg-") + IdWorker.getId();
        String operator = MessageContextSupport.currentOperatorUsername();
        String traceId = MessageContextSupport.trimToNull(MDC.get("traceId"));
        LocalDateTime now = LocalDateTime.now(clock);

        List<MessageSendItemResult> itemResults = new ArrayList<>(targets.size());
        int successCount = 0;

        for (DeliveryTarget target : targets) {
            long startNanos = System.nanoTime();
            SmsChannelClient.ChannelDeliveryOutcome outcome;
            if (!target.validForDelivery()) {
                outcome = new SmsChannelClient.ChannelDeliveryOutcome(
                        false, null, target.errorCode(), target.errorMessage());
            } else {
                outcome = deliveryExecutor.deliverSingleTarget(
                        channel,
                        channelType,
                        contentType,
                        target.rawReceiver(),
                        providerTemplateId,
                        rendered.renderedSubject(),
                        rendered.renderedContent(),
                        rendered.renderedCard(),
                        smsParamOrder,
                        safeVariables,
                        normalizedMentionMobiles,
                        normalizedMentionUserIds,
                        mentionAll
                );
            }
            long durationMs = Math.max(0L, (System.nanoTime() - startNanos) / 1_000_000L);
            long logId = IdWorker.getId();

            ExtMessageLog inserted = deliveryExecutor.insertSingleLog(
                    logId,
                    effectiveTenantId,
                    batchId,
                    logId,
                    null,
                    channel,
                    channelType,
                    template.getId(),
                    template.getTemplateCode(),
                    target.receiverType(),
                    target.receiverUserId(),
                    target.receiverMasked(),
                    target.rawReceiver(),
                    rendered.renderedSubject(),
                    buildSnippetContent(channelType, providerTemplateId, rendered),
                    resendPayloadJson,
                    outcome,
                    durationMs,
                    isTest,
                    target.validForDelivery(),
                    bizType,
                    bizId,
                    traceId,
                    operator,
                    now
            );

            boolean itemSuccess = outcome != null && outcome.success();
            if (itemSuccess) {
                successCount++;
            }
            itemResults.add(new MessageSendItemResult(
                    inserted.getId(),
                    inserted.getReceiverMasked(),
                    itemSuccess,
                    inserted.getErrorCode(),
                    inserted.getErrorMessage()
            ));
        }

        int totalCount = itemResults.size();
        int failedCount = totalCount - successCount;
        MessageSendStatus batchStatus = resolveBatchStatus(totalCount, successCount, failedCount);
        return new MessageSendResult(
                batchId,
                batchStatus,
                totalCount,
                successCount,
                failedCount,
                Collections.unmodifiableList(itemResults)
        );
    }

    private ExtMessageTemplate resolveTemplate(Long effectiveTenantId, Long templateId, String rawTemplateCode) {
        if (templateId != null) {
            ExtMessageTemplate byId = TenantContextHolder.runWithTenant(effectiveTenantId, () ->
                    templateMapper.selectOne(
                            new LambdaQueryWrapper<ExtMessageTemplate>()
                                    .eq(ExtMessageTemplate::getTenantId, effectiveTenantId)
                                    .eq(ExtMessageTemplate::getId, templateId)
                    )
            );
            if (byId == null) {
                throw new BusinessException(ExtMessageResultCode.MESSAGE_TEMPLATE_NOT_FOUND);
            }
            if (!Objects.equals(byId.getStatus(), 0)) {
                throw new BusinessException(ExtMessageResultCode.MESSAGE_TEMPLATE_DISABLED);
            }
            return byId;
        }

        String code = MessageContextSupport.trimToNull(rawTemplateCode);
        if (code == null) {
            throw new BusinessException(ExtMessageResultCode.MESSAGE_TEMPLATE_NOT_FOUND, "必须指定模板主键或模板编码");
        }

        ExtMessageTemplate ownTemplate = TenantContextHolder.runWithTenant(effectiveTenantId, () ->
                templateMapper.selectOne(
                        new LambdaQueryWrapper<ExtMessageTemplate>()
                                .eq(ExtMessageTemplate::getTenantId, effectiveTenantId)
                                .eq(ExtMessageTemplate::getTemplateCode, code)
                )
        );
        if (ownTemplate != null) {
            if (!Objects.equals(ownTemplate.getStatus(), 0)) {
                throw new BusinessException(ExtMessageResultCode.MESSAGE_TEMPLATE_DISABLED);
            }
            return ownTemplate;
        }

        // 若为非平台租户且允许平台共享兜底，可尝试读取 tenant_id=0 且显式标记 platform_shared=1 的 SMS/EMAIL 模板
        if (!Objects.equals(effectiveTenantId, SolidConstants.PLATFORM_TENANT_ID)
                && properties.isAllowPlatformFallback()
                && deliveryExecutor.isCallerTenantAvailable(effectiveTenantId)) {
            ExtMessageTemplate platformTemplate = TenantContextHolder.runWithTenant(
                    SolidConstants.PLATFORM_TENANT_ID,
                    () -> templateMapper.selectOne(
                            new LambdaQueryWrapper<ExtMessageTemplate>()
                                    .eq(ExtMessageTemplate::getTenantId, SolidConstants.PLATFORM_TENANT_ID)
                                    .eq(ExtMessageTemplate::getTemplateCode, code)
                                    .eq(ExtMessageTemplate::getStatus, 0)
                                    .eq(ExtMessageTemplate::getPlatformShared, 1)
                                    .in(ExtMessageTemplate::getChannelType,
                                            List.of(MessageChannelType.SMS.name(), MessageChannelType.EMAIL.name()))
                    )
            );
            if (platformTemplate != null) {
                return platformTemplate;
            }
        }

        throw new BusinessException(ExtMessageResultCode.MESSAGE_TEMPLATE_NOT_FOUND, "消息模板不存在或无权访问: " + code);
    }

    private ExtMessageChannel resolveChannel(
            Long effectiveTenantId,
            ExtMessageTemplate template,
            MessageChannelType channelType,
            Long explicitChannelId,
            String explicitChannelCode
    ) {
        String normalizedCode = MessageContextSupport.trimToNull(explicitChannelCode);
        // 1. 最高优先级：显式指定渠道（严格限定调用方当前租户，绝不越权或触发平台兜底）
        if (explicitChannelId != null || normalizedCode != null) {
            ExtMessageChannel explicit = TenantContextHolder.runWithTenant(effectiveTenantId, () -> {
                LambdaQueryWrapper<ExtMessageChannel> wrapper = new LambdaQueryWrapper<ExtMessageChannel>()
                        .eq(ExtMessageChannel::getTenantId, effectiveTenantId);
                if (explicitChannelId != null) {
                    wrapper.eq(ExtMessageChannel::getId, explicitChannelId);
                } else {
                    wrapper.eq(ExtMessageChannel::getChannelCode, normalizedCode);
                }
                return channelMapper.selectOne(wrapper);
            });
            if (explicit == null) {
                throw new BusinessException(ExtMessageResultCode.MESSAGE_CHANNEL_NOT_FOUND);
            }
            if (!Objects.equals(explicit.getStatus(), 0)) {
                throw new BusinessException(ExtMessageResultCode.MESSAGE_CHANNEL_DISABLED);
            }
            if (!channelType.name().equalsIgnoreCase(explicit.getChannelType())) {
                throw new BusinessException(
                        ExtMessageResultCode.MESSAGE_TEMPLATE_CONTENT_TYPE_INVALID,
                        "显式指定的渠道通道类型与模板适用通道类型不匹配"
                );
            }
            return explicit;
        }

        boolean usingPlatformTemplate = Objects.equals(template.getTenantId(), SolidConstants.PLATFORM_TENANT_ID)
                && !Objects.equals(effectiveTenantId, SolidConstants.PLATFORM_TENANT_ID);

        // 2. 模板直接绑定的自有渠道（仅当模板属于调用方同租户时直接按 ID 解析）
        if (!usingPlatformTemplate && template.getChannelId() != null) {
            ExtMessageChannel bound = TenantContextHolder.runWithTenant(effectiveTenantId, () ->
                    channelMapper.selectOne(
                            new LambdaQueryWrapper<ExtMessageChannel>()
                                    .eq(ExtMessageChannel::getTenantId, effectiveTenantId)
                                    .eq(ExtMessageChannel::getId, template.getChannelId())
                    )
            );
            if (bound == null) {
                throw new BusinessException(ExtMessageResultCode.MESSAGE_CHANNEL_NOT_FOUND, "模板绑定的消息渠道不存在");
            }
            if (!Objects.equals(bound.getStatus(), 0)) {
                throw new BusinessException(ExtMessageResultCode.MESSAGE_CHANNEL_DISABLED, "模板绑定的消息渠道已停用");
            }
            if (!channelType.name().equalsIgnoreCase(bound.getChannelType())) {
                throw new BusinessException(
                        ExtMessageResultCode.MESSAGE_TEMPLATE_CONTENT_TYPE_INVALID,
                        "模板绑定渠道类型与模板适用通道类型不匹配"
                );
            }
            return bound;
        }

        // 3. 当前租户内同通道类型的默认启用渠道（is_default=1 AND status=0）
        ExtMessageChannel tenantDefault = TenantContextHolder.runWithTenant(effectiveTenantId, () ->
                channelMapper.selectOne(
                        new LambdaQueryWrapper<ExtMessageChannel>()
                                .eq(ExtMessageChannel::getTenantId, effectiveTenantId)
                                .eq(ExtMessageChannel::getChannelType, channelType.name())
                                .eq(ExtMessageChannel::getIsDefault, 1)
                                .eq(ExtMessageChannel::getStatus, 0)
                )
        );
        if (tenantDefault != null) {
            return tenantDefault;
        }

        if (Objects.equals(effectiveTenantId, SolidConstants.PLATFORM_TENANT_ID)) {
            throw new BusinessException(
                    ExtMessageResultCode.MESSAGE_CHANNEL_NOT_FOUND,
                    "平台默认租户未配置启用的默认 " + channelType.name() + " 渠道"
            );
        }

        // 4. 受控平台共享兜底：须同时满足总开关放行、租户可用、无同类型自有启用渠道、且仅限 SMS/EMAIL
        deliveryExecutor.assertPlatformFallbackEligible(effectiveTenantId, channelType);

        Long ownEnabledCount = TenantContextHolder.runWithTenant(effectiveTenantId, () ->
                channelMapper.selectCount(
                        new LambdaQueryWrapper<ExtMessageChannel>()
                                .eq(ExtMessageChannel::getTenantId, effectiveTenantId)
                                .eq(ExtMessageChannel::getChannelType, channelType.name())
                                .eq(ExtMessageChannel::getStatus, 0)
                )
        );
        if (ownEnabledCount != null && ownEnabledCount > 0L) {
            throw new BusinessException(
                    ExtMessageResultCode.MESSAGE_PLATFORM_FALLBACK_UNAVAILABLE,
                    "本租户已配置自有启用渠道，请设置默认渠道或显式指定渠道编码"
            );
        }

        // 若平台共享模板绑定了平台渠道且符合 shared+enabled+type 条件则优先，否则回退平台共享默认渠道
        if (usingPlatformTemplate && template.getChannelId() != null) {
            ExtMessageChannel boundPlatform = TenantContextHolder.runWithTenant(
                    SolidConstants.PLATFORM_TENANT_ID,
                    () -> channelMapper.selectOne(
                            new LambdaQueryWrapper<ExtMessageChannel>()
                                    .eq(ExtMessageChannel::getTenantId, SolidConstants.PLATFORM_TENANT_ID)
                                    .eq(ExtMessageChannel::getId, template.getChannelId())
                                    .eq(ExtMessageChannel::getChannelType, channelType.name())
                                    .eq(ExtMessageChannel::getPlatformShared, 1)
                                    .eq(ExtMessageChannel::getStatus, 0)
                    )
            );
            if (boundPlatform != null) {
                return boundPlatform;
            }
        }

        ExtMessageChannel platformDefault = TenantContextHolder.runWithTenant(
                SolidConstants.PLATFORM_TENANT_ID,
                () -> channelMapper.selectOne(
                        new LambdaQueryWrapper<ExtMessageChannel>()
                                .eq(ExtMessageChannel::getTenantId, SolidConstants.PLATFORM_TENANT_ID)
                                .eq(ExtMessageChannel::getChannelType, channelType.name())
                                .eq(ExtMessageChannel::getIsDefault, 1)
                                .eq(ExtMessageChannel::getPlatformShared, 1)
                                .eq(ExtMessageChannel::getStatus, 0)
                )
        );
        if (platformDefault == null) {
            throw new BusinessException(
                    ExtMessageResultCode.MESSAGE_PLATFORM_FALLBACK_UNAVAILABLE,
                    "平台未配置可用的 " + channelType.name() + " 共享默认兜底渠道"
            );
        }
        return platformDefault;
    }

    private List<DeliveryTarget> resolveAndValidateTargets(
            Long effectiveTenantId,
            ExtMessageChannel channel,
            MessageChannelType channelType,
            List<String> rawReceivers,
            List<Long> rawUserIds
    ) {
        int batchLimit = Math.min(
                Math.max(1, properties.getMaxReceiversPerBatch()),
                RemoteUserService.MAX_CONTACT_ADDRESS_BATCH_SIZE
        );

        List<String> explicitList = normalizeDistinctReceivers(rawReceivers);
        List<Long> distinctUserIds = normalizeDistinctUserIds(rawUserIds);

        if (MessageContextSupport.isRobotChannel(channelType)) {
            if (explicitList.size() + distinctUserIds.size() > batchLimit) {
                throw new BusinessException(
                        ExtMessageResultCode.MESSAGE_RECEIVER_INVALID,
                        "群机器人通知单批附加目标数不能超过 " + batchLimit
                );
            }
            String logicalName = MessageContextSupport.buildLogicalChannelName(
                    channel.getTenantId(), channel.getChannelCode());
            String masked = MessageContextSupport.maskReceiver(MessageReceiverType.ROBOT, channel.getChannelName());
            return List.of(DeliveryTarget.valid(
                    MessageReceiverType.ROBOT, null, logicalName, masked));
        }

        int totalCandidates = explicitList.size() + distinctUserIds.size();
        if (totalCandidates == 0) {
            throw new BusinessException(ExtMessageResultCode.MESSAGE_RECEIVER_INVALID, "接收人或目标地址列表不能为空");
        }
        if (totalCandidates > batchLimit) {
            throw new BusinessException(
                    ExtMessageResultCode.MESSAGE_RECEIVER_INVALID,
                    "单批发送目标总人数不能超过 " + batchLimit + " 人"
            );
        }

        MessageReceiverType directType = channelType == MessageChannelType.SMS
                ? MessageReceiverType.PHONE
                : MessageReceiverType.EMAIL;

        // 1. 强校验全部显式地址格式（存在任意格式非法即拒绝整批）
        Set<String> seenAddresses = new LinkedHashSet<>();
        List<DeliveryTarget> targets = new ArrayList<>(totalCandidates);
        for (String receiver : explicitList) {
            if (!isValidDirectAddress(channelType, receiver)) {
                throw new BusinessException(
                        ExtMessageResultCode.MESSAGE_RECEIVER_INVALID,
                        (channelType == MessageChannelType.SMS ? "目标手机号格式不合法: " : "目标邮箱格式不合法: ")
                                + MessageContextSupport.maskReceiver(directType, receiver)
                );
            }
            if (seenAddresses.add(receiver)) {
                targets.add(DeliveryTarget.valid(
                        directType,
                        null,
                        receiver,
                        MessageContextSupport.maskReceiver(directType, receiver)
                ));
            }
        }

        // 2. 批量解析内部用户联系地址：缺失/停用/未绑定手机或邮箱的单目标单独记 FAILED(retryable=0)，绝不阻断同批有效用户
        if (!distinctUserIds.isEmpty()) {
            RemoteUserService userService = remoteUserServiceProvider != null
                    ? remoteUserServiceProvider.getIfAvailable()
                    : null;
            Map<Long, UserContactAddressDTO> contactMap = new LinkedHashMap<>();
            if (userService != null) {
                List<UserContactAddressDTO> resolved = userService.listContactAddresses(
                        effectiveTenantId, distinctUserIds);
                if (resolved != null) {
                    for (UserContactAddressDTO dto : resolved) {
                        if (dto != null && dto.userId() != null) {
                            contactMap.put(dto.userId(), dto);
                        }
                    }
                }
            }

            for (Long uid : distinctUserIds) {
                UserContactAddressDTO contact = contactMap.get(uid);
                if (contact == null) {
                    targets.add(DeliveryTarget.unresolvable(
                            uid,
                            "用户#" + uid,
                            String.valueOf(ExtMessageResultCode.MESSAGE_RECEIVER_INVALID.getCode()),
                            "系统内部用户不存在或已停用"
                    ));
                    continue;
                }
                String rawAddr = channelType == MessageChannelType.SMS
                        ? MessageContextSupport.trimToNull(contact.phone())
                        : MessageContextSupport.trimToNull(contact.email());
                if (rawAddr == null || !isValidDirectAddress(channelType, rawAddr)) {
                    String displayUser = StringUtils.hasText(contact.username())
                            ? contact.username().trim()
                            : "用户#" + uid;
                    targets.add(DeliveryTarget.unresolvable(
                            uid,
                            MessageContextSupport.truncate(displayUser, 128),
                            String.valueOf(ExtMessageResultCode.MESSAGE_RECEIVER_INVALID.getCode()),
                            channelType == MessageChannelType.SMS
                                    ? "目标内部用户未绑定有效手机号码"
                                    : "目标内部用户未绑定有效电子邮箱"
                    ));
                    continue;
                }
                if (seenAddresses.add(rawAddr)) {
                    targets.add(DeliveryTarget.valid(
                            directType,
                            uid,
                            rawAddr,
                            MessageContextSupport.maskReceiver(directType, rawAddr)
                    ));
                }
            }
        }

        return targets;
    }

    private static boolean isValidDirectAddress(MessageChannelType channelType, String address) {
        if (channelType == MessageChannelType.SMS) {
            return ValidatorUtil.isMobile(address);
        }
        return ValidatorUtil.isEmail(address);
    }

    private static List<String> normalizeDistinctReceivers(List<String> source) {
        if (CollectionUtils.isEmpty(source)) {
            return Collections.emptyList();
        }
        Set<String> distinct = new LinkedHashSet<>(source.size());
        for (String item : source) {
            String trimmed = MessageContextSupport.trimToNull(item);
            if (trimmed != null) {
                distinct.add(trimmed);
            }
        }
        return new ArrayList<>(distinct);
    }

    private static List<Long> normalizeDistinctUserIds(List<Long> source) {
        if (CollectionUtils.isEmpty(source)) {
            return Collections.emptyList();
        }
        Set<Long> distinct = new LinkedHashSet<>(source.size());
        for (Long id : source) {
            if (id != null && id > 0L) {
                distinct.add(id);
            }
        }
        return new ArrayList<>(distinct);
    }

    private static List<String> normalizeStringList(List<String> source) {
        if (CollectionUtils.isEmpty(source)) {
            return Collections.emptyList();
        }
        List<String> list = new ArrayList<>(source.size());
        for (String item : source) {
            String trimmed = MessageContextSupport.trimToNull(item);
            if (trimmed != null) {
                list.add(trimmed);
            }
        }
        return list;
    }

    private static String buildSnippetContent(
            MessageChannelType channelType,
            String providerTemplateId,
            MessageTemplateRenderEngine.RenderedPayload rendered
    ) {
        if (rendered != null && StringUtils.hasText(rendered.renderedContent())) {
            return rendered.renderedContent();
        }
        if (channelType == MessageChannelType.SMS) {
            return "短信模板 [" + (StringUtils.hasText(providerTemplateId) ? providerTemplateId : "-") + "]";
        }
        return "";
    }

    private static MessageSendStatus resolveBatchStatus(int totalCount, int successCount, int failedCount) {
        if (totalCount == 0) {
            return MessageSendStatus.SKIPPED;
        }
        if (failedCount == 0) {
            return MessageSendStatus.SUCCESS;
        }
        if (successCount == 0) {
            return MessageSendStatus.FAILED;
        }
        return MessageSendStatus.PARTIAL_SUCCESS;
    }

    private record DeliveryTarget(
            boolean validForDelivery,
            MessageReceiverType receiverType,
            Long receiverUserId,
            String rawReceiver,
            String receiverMasked,
            String errorCode,
            String errorMessage
    ) {
        static DeliveryTarget valid(
                MessageReceiverType receiverType,
                Long receiverUserId,
                String rawReceiver,
                String receiverMasked
        ) {
            return new DeliveryTarget(
                    true, receiverType, receiverUserId, rawReceiver, receiverMasked, null, null);
        }

        static DeliveryTarget unresolvable(
                Long receiverUserId,
                String receiverMasked,
                String errorCode,
                String errorMessage
        ) {
            return new DeliveryTarget(
                    false, MessageReceiverType.USER_ID, receiverUserId, null, receiverMasked, errorCode, errorMessage);
        }
    }
}
