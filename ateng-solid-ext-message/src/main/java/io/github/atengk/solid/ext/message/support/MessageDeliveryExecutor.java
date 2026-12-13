package io.github.atengk.solid.ext.message.support;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.toolkit.IdWorker;
import io.github.atengk.boot.core.context.TenantContextHolder;
import io.github.atengk.boot.core.exception.BusinessException;
import io.github.atengk.boot.core.util.JsonUtil;
import io.github.atengk.boot.notification.channel.NotificationChannel;
import io.github.atengk.boot.notification.model.NotificationMessage;
import io.github.atengk.boot.notification.template.NotificationOperations;
import io.github.atengk.solid.common.constant.SolidConstants;
import io.github.atengk.solid.common.spi.message.MessageChannelType;
import io.github.atengk.solid.ext.message.entity.ExtMessageChannel;
import io.github.atengk.solid.ext.message.entity.ExtMessageLog;
import io.github.atengk.solid.ext.message.enums.ExtMessageResultCode;
import io.github.atengk.solid.ext.message.enums.MessageContentType;
import io.github.atengk.solid.ext.message.enums.MessageLogStatus;
import io.github.atengk.solid.ext.message.enums.MessageReceiverType;
import io.github.atengk.solid.ext.message.mapper.ExtMessageChannelMapper;
import io.github.atengk.solid.ext.message.mapper.ExtMessageLogMapper;
import io.github.atengk.solid.ext.message.model.MessageCardConfig;
import io.github.atengk.solid.ext.message.model.MessageChannelPublicConfig;
import io.github.atengk.solid.ext.message.model.MessageChannelSecretConfig;
import io.github.atengk.solid.ext.message.model.MessageResendPayload;
import io.github.atengk.solid.ext.message.properties.SolidExtMessageProperties;
import io.github.atengk.solid.system.api.service.RemoteTenantService;
import lombok.RequiredArgsConstructor;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.util.StringUtils;

import java.nio.charset.StandardCharsets;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;
import java.util.Objects;

/**
 * 多通道单目标物理投递、平台共享租户校验、重发快照裁剪与台账持久化共享执行器（零 Servlet 依赖）。
 *
 * @author Ateng
 * @since 2026-12-13
 */
@RequiredArgsConstructor
public class MessageDeliveryExecutor {

    private final ExtMessageChannelMapper channelMapper;
    private final ExtMessageLogMapper logMapper;
    private final MessageChannelCodec channelCodec;
    private final MessageWebhookSecurityGuard webhookSecurityGuard;
    private final SolidExtMessageProperties properties;
    private final ObjectProvider<RemoteTenantService> remoteTenantServiceProvider;
    private final ObjectProvider<NotificationOperations> notificationOperationsProvider;
    private final ObjectProvider<SmsChannelClient> smsChannelClientProvider;
    private final ObjectProvider<MailChannelClient> mailChannelClientProvider;

    /**
     * 校验调用方业务租户当前可用性（若装配了 {@link RemoteTenantService} 且租户不存在、停用或过期则返回 {@code false}）。
     *
     * @param tenantId 目标租户主键
     * @return 可用返回 {@code true}
     */
    public boolean isCallerTenantAvailable(Long tenantId) {
        if (tenantId == null || Objects.equals(tenantId, SolidConstants.PLATFORM_TENANT_ID)) {
            return true;
        }
        RemoteTenantService remoteTenantService = remoteTenantServiceProvider != null
                ? remoteTenantServiceProvider.getIfAvailable()
                : null;
        if (remoteTenantService == null) {
            return true;
        }
        return remoteTenantService.isTenantAvailable(tenantId);
    }

    /**
     * 校验平台共享兜底准入条件：仅非平台租户在开启兜底且租户自身可用时放行，且通道仅限 {@code SMS}/{@code EMAIL}。
     *
     * @param callerTenantId 发起租户主键
     * @param channelType    通道类型
     */
    public void assertPlatformFallbackEligible(Long callerTenantId, MessageChannelType channelType) {
        if (!properties.isAllowPlatformFallback()) {
            throw new BusinessException(
                    ExtMessageResultCode.MESSAGE_PLATFORM_FALLBACK_UNAVAILABLE,
                    "未开启平台共享兜底开关，请配置本租户自有可用渠道"
            );
        }
        if (channelType != MessageChannelType.SMS && channelType != MessageChannelType.EMAIL) {
            throw new BusinessException(
                    ExtMessageResultCode.MESSAGE_PLATFORM_FALLBACK_UNAVAILABLE,
                    "协同群机器人渠道禁止跨租户回落至平台共享渠道"
            );
        }
        if (!isCallerTenantAvailable(callerTenantId)) {
            throw new BusinessException(
                    ExtMessageResultCode.MESSAGE_PLATFORM_FALLBACK_UNAVAILABLE,
                    "当前租户不存在、已停用或已过期，禁止回落平台共享渠道"
            );
        }
    }

    /**
     * 强锁检查：严禁将非平台租户自建短信模板路由至平台共享短信渠道（防止借平台签名或配额发送未备案短信）。
     *
     * @param channelType     通道类型
     * @param templateTenantId 模板所属租户主键
     * @param channelTenantId  实际渠道所属租户主键
     */
    public void assertSmsTemplateChannelOwnership(
            MessageChannelType channelType,
            Long templateTenantId,
            Long channelTenantId
    ) {
        if (channelType == MessageChannelType.SMS
                && Objects.equals(channelTenantId, SolidConstants.PLATFORM_TENANT_ID)
                && !Objects.equals(templateTenantId, SolidConstants.PLATFORM_TENANT_ID)) {
            throw new BusinessException(
                    ExtMessageResultCode.MESSAGE_SMS_TEMPLATE_CHANNEL_MISMATCH,
                    "业务租户自建短信模板禁止路由至平台共享短信渠道"
            );
        }
    }

    /**
     * 按通道策略触发短信单日配额预检与原子累加（配额始终记入发起请求的业务租户名下）。
     *
     * @param channelType    通道类型
     * @param callerTenantId 发起租户主键
     * @param channelCode    实际短信渠道编码
     * @param smsCount       拟发送短信条数
     * @param publicConfig   渠道公开配置
     */
    public void checkSmsBudgetIfNeeded(
            MessageChannelType channelType,
            Long callerTenantId,
            String channelCode,
            long smsCount,
            MessageChannelPublicConfig publicConfig
    ) {
        if (channelType != MessageChannelType.SMS || smsCount <= 0L) {
            return;
        }
        SmsChannelClient smsClient = smsChannelClientProvider != null
                ? smsChannelClientProvider.getIfAvailable()
                : null;
        if (smsClient == null) {
            return;
        }
        Long channelQuota = publicConfig != null ? publicConfig.getDailyQuota() : null;
        smsClient.checkDailyBudget(
                callerTenantId,
                channelCode,
                smsCount,
                channelQuota,
                properties.getDefaultSmsDailyQuota()
        );
    }

    /**
     * 根据渠道主键（优先）或渠道编码重新加载当前最新启用态渠道配置（确保重发使用最新凭据、绝不复用停用或已删除旧配置）。
     *
     * @param callerTenantId  发起业务租户主键
     * @param channelTenantId 原渠道所属租户主键
     * @param channelId       原渠道主键（可空）
     * @param channelCode     原渠道编码
     * @param channelType     期望通道类型
     * @return 当前最新的启用态渠道实体
     */
    public ExtMessageChannel loadLatestEnabledChannelForResend(
            Long callerTenantId,
            Long channelTenantId,
            Long channelId,
            String channelCode,
            MessageChannelType channelType
    ) {
        boolean isPlatformChannel = Objects.equals(channelTenantId, SolidConstants.PLATFORM_TENANT_ID)
                && !Objects.equals(callerTenantId, SolidConstants.PLATFORM_TENANT_ID);
        long queryTenantId = isPlatformChannel ? SolidConstants.PLATFORM_TENANT_ID : callerTenantId;

        if (isPlatformChannel) {
            assertPlatformFallbackEligible(callerTenantId, channelType);
        }

        ExtMessageChannel latest = TenantContextHolder.runWithTenant(queryTenantId, () -> {
            ExtMessageChannel found = null;
            if (channelId != null) {
                found = channelMapper.selectOne(
                        new LambdaQueryWrapper<ExtMessageChannel>()
                                .eq(ExtMessageChannel::getTenantId, queryTenantId)
                                .eq(ExtMessageChannel::getId, channelId)
                );
            }
            if (found == null && StringUtils.hasText(channelCode)) {
                found = channelMapper.selectOne(
                        new LambdaQueryWrapper<ExtMessageChannel>()
                                .eq(ExtMessageChannel::getTenantId, queryTenantId)
                                .eq(ExtMessageChannel::getChannelCode, channelCode.trim())
                );
            }
            return found;
        });

        if (latest == null) {
            if (isPlatformChannel) {
                throw new BusinessException(
                        ExtMessageResultCode.MESSAGE_PLATFORM_FALLBACK_UNAVAILABLE,
                        "原平台共享渠道已不存在，无法重发"
                );
            }
            throw new BusinessException(ExtMessageResultCode.MESSAGE_CHANNEL_NOT_FOUND, "原投递渠道已不存在，无法重发");
        }
        if (!Objects.equals(latest.getStatus(), 0)) {
            if (isPlatformChannel) {
                throw new BusinessException(
                        ExtMessageResultCode.MESSAGE_PLATFORM_FALLBACK_UNAVAILABLE,
                        "原平台共享渠道已停用，禁止重发"
                );
            }
            throw new BusinessException(ExtMessageResultCode.MESSAGE_CHANNEL_DISABLED, "原投递渠道已停用，禁止重发");
        }
        if (isPlatformChannel && !Objects.equals(latest.getPlatformShared(), 1)) {
            throw new BusinessException(
                    ExtMessageResultCode.MESSAGE_PLATFORM_FALLBACK_UNAVAILABLE,
                    "原渠道已取消平台共享资格，禁止重发"
            );
        }
        if (!channelType.name().equalsIgnoreCase(latest.getChannelType())) {
            throw new BusinessException(
                    ExtMessageResultCode.MESSAGE_CHANNEL_CONFIG_INVALID,
                    "渠道类型与发送记录不一致，禁止重发"
            );
        }
        return latest;
    }

    /**
     * 使用指定最新渠道配置执行单目标物理投递。
     *
     * @param channel            最新启用态渠道实体
     * @param channelType        通道类型
     * @param contentType        正文体裁
     * @param receiver           真实目标接收地址（SMS 为手机号，EMAIL 为邮箱，ROBOT 传入通道名或逻辑名）
     * @param providerTemplateId 云短信厂商审核模板标识
     * @param renderedSubject    渲染后标题或主题
     * @param renderedContent    渲染后正文内容
     * @param renderedCard       渲染后卡片配置
     * @param smsParamOrder      短信有序参数名列表
     * @param variables          扁平变量键值字典
     * @param mentionMobiles     群机器人提醒手机号列表
     * @param mentionUserIds     群机器人提醒用户标识列表
     * @param mentionAll         群机器人是否全员提醒
     * @return 单目标物理投递回执
     */
    public SmsChannelClient.ChannelDeliveryOutcome deliverSingleTarget(
            ExtMessageChannel channel,
            MessageChannelType channelType,
            MessageContentType contentType,
            String receiver,
            String providerTemplateId,
            String renderedSubject,
            String renderedContent,
            MessageCardConfig renderedCard,
            List<String> smsParamOrder,
            Map<String, String> variables,
            List<String> mentionMobiles,
            List<String> mentionUserIds,
            boolean mentionAll
    ) {
        MessageChannelPublicConfig pub = channelCodec.deserializePublicConfig(channel.getPublicConfigJson());
        MessageChannelSecretConfig sec = channelCodec.deserializeSecretConfig(channel.getSecretConfigJson());
        String logicalName = MessageContextSupport.buildLogicalChannelName(channel.getTenantId(), channel.getChannelCode());

        if (MessageContextSupport.isRobotChannel(channelType)) {
            NotificationChannel notificationChannel = MessageRobotDispatchSupport.buildNotificationChannel(
                    logicalName, channelType, pub, sec, webhookSecurityGuard);
            NotificationMessage robotMessage = MessageRobotDispatchSupport.buildNotificationMessage(
                    contentType, renderedSubject, renderedContent, renderedCard,
                    mentionMobiles, mentionUserIds, mentionAll);
            NotificationOperations operations = notificationOperationsProvider != null
                    ? notificationOperationsProvider.getIfAvailable()
                    : null;
            return MessageRobotDispatchSupport.dispatchRobot(operations, notificationChannel, robotMessage);
        }

        if (channelType == MessageChannelType.SMS) {
            SmsChannelClient smsClient = smsChannelClientProvider != null
                    ? smsChannelClientProvider.getIfAvailable()
                    : null;
            if (smsClient == null) {
                return new SmsChannelClient.ChannelDeliveryOutcome(
                        false,
                        null,
                        String.valueOf(ExtMessageResultCode.MESSAGE_DELIVERY_FAILED.getCode()),
                        "短信底座未装配，无法发起短信投递"
                );
            }
            return smsClient.sendSms(
                    logicalName, pub, sec, receiver, providerTemplateId, smsParamOrder, variables);
        }

        MailChannelClient mailClient = mailChannelClientProvider != null
                ? mailChannelClientProvider.getIfAvailable()
                : null;
        if (mailClient == null) {
            return new SmsChannelClient.ChannelDeliveryOutcome(
                    false,
                    null,
                    String.valueOf(ExtMessageResultCode.MESSAGE_DELIVERY_FAILED.getCode()),
                    "邮件底座未装配，无法发起邮件投递"
            );
        }
        boolean html = contentType == MessageContentType.HTML;
        return mailClient.sendMail(logicalName, pub, sec, receiver, renderedSubject, renderedContent, html);
    }

    /**
     * 序列化重发上下文并校验字节上限（超出 {@code maxResendPayloadBytes} 时安全退化返回 {@code null}，由外层降级为不可重发）。
     *
     * @param payload 重发上下文对象
     * @return 合规字节数内的 JSON 字符串，超限时返回 {@code null}
     */
    public String serializeResendPayloadIfWithinLimit(MessageResendPayload payload) {
        if (payload == null) {
            return null;
        }
        String json = JsonUtil.toJsonString(payload);
        if (!StringUtils.hasText(json)) {
            return null;
        }
        int bytes = json.getBytes(StandardCharsets.UTF_8).length;
        if (bytes > properties.getMaxResendPayloadBytes()) {
            return null;
        }
        return json;
    }

    /**
     * 写入单目标发送台账行（严格恪守按需加密存储边界：仅正式、可重发且失败记录落库加密收件人与重发载荷）。
     *
     * @param logId            预生成台账主键
     * @param tenantId         发起租户主键
     * @param batchId          批次号
     * @param rootLogId        重发链根日志主键
     * @param retryFromLogId   重发来源失败日志主键（初次发送传 {@code null}）
     * @param channel          投递渠道（可空）
     * @param channelType      通道类型
     * @param templateId       模板主键（可空）
     * @param templateCode     模板编码
     * @param receiverType     目标类型
     * @param receiverUserId   内部用户主键（显式目标传 {@code null}）
     * @param receiverMasked   脱敏目标展示串
     * @param rawReceiver      真实联系地址（仅在需加密留存时写入）
     * @param renderedSubject  渲染后标题/主题
     * @param renderedContent  渲染后正文摘要源串
     * @param resendPayloadJson 序列化重发上下文 JSON（超限传 {@code null}）
     * @param outcome          投递结果
     * @param durationMs       投递耗时（毫秒）
     * @param isTest           是否测试发送
     * @param retryableTarget  目标本身是否具备重试资格（如未绑定手机号的用户为 {@code false}）
     * @param bizType          业务类型
     * @param bizId            业务主键
     * @param traceId          链路追踪标识
     * @param operator         触发人账号
     * @param now              当前时间戳
     * @return 已落库的台账实体
     */
    public ExtMessageLog insertSingleLog(
            long logId,
            Long tenantId,
            String batchId,
            long rootLogId,
            Long retryFromLogId,
            ExtMessageChannel channel,
            MessageChannelType channelType,
            Long templateId,
            String templateCode,
            MessageReceiverType receiverType,
            Long receiverUserId,
            String receiverMasked,
            String rawReceiver,
            String renderedSubject,
            String renderedContent,
            String resendPayloadJson,
            SmsChannelClient.ChannelDeliveryOutcome outcome,
            long durationMs,
            boolean isTest,
            boolean retryableTarget,
            String bizType,
            String bizId,
            String traceId,
            String operator,
            LocalDateTime now
    ) {
        boolean success = outcome != null && outcome.success();
        boolean persistRetrySecrets = !isTest
                && !success
                && retryableTarget
                && StringUtils.hasText(rawReceiver)
                && StringUtils.hasText(resendPayloadJson);

        int maxSnippetChars = Math.max(256, properties.getRenderedSnippetMaxChars());

        ExtMessageLog entity = new ExtMessageLog();
        entity.setId(logId);
        entity.setTenantId(tenantId);
        entity.setBatchId(MessageContextSupport.truncate(batchId, 64));
        entity.setRootLogId(rootLogId);
        entity.setRetryFromLogId(retryFromLogId);
        entity.setChannelId(channel != null ? channel.getId() : null);
        entity.setChannelCode(channel != null ? MessageContextSupport.truncate(channel.getChannelCode(), 64) : null);
        entity.setChannelTenantId(channel != null ? channel.getTenantId() : null);
        entity.setChannelType(channelType.name());
        entity.setTemplateId(templateId);
        entity.setTemplateCode(MessageContextSupport.truncate(templateCode, 64));
        entity.setReceiverType(receiverType.name());
        entity.setReceiverUserId(receiverUserId);
        entity.setReceiverMasked(MessageContextSupport.truncate(
                StringUtils.hasText(receiverMasked) ? receiverMasked : "***", 128));
        entity.setReceiverEncrypted(persistRetrySecrets ? rawReceiver : null);
        entity.setRenderedSubject(MessageContextSupport.truncate(renderedSubject, 255));
        entity.setRenderedSnippet(MessageContextSupport.truncate(renderedContent, maxSnippetChars));
        entity.setResendPayloadJson(persistRetrySecrets ? resendPayloadJson : null);
        entity.setStatus(success ? MessageLogStatus.SUCCESS.name() : MessageLogStatus.FAILED.name());
        entity.setErrorCode(success || outcome == null ? null : MessageContextSupport.truncate(outcome.errorCode(), 64));
        entity.setErrorMessage(success || outcome == null
                ? null
                : MessageContextSupport.sanitizeErrorMessage(outcome.errorMessage()));
        entity.setProviderMsgId(outcome != null ? MessageContextSupport.truncate(outcome.providerMsgId(), 128) : null);
        entity.setDurationMs(Math.max(0L, durationMs));
        entity.setIsTest(isTest ? 1 : 0);
        entity.setRetryable(persistRetrySecrets ? 1 : 0);
        entity.setRetryCount(0);
        entity.setRetryResolved(0);
        entity.setBizType(MessageContextSupport.truncate(MessageContextSupport.trimToNull(bizType), 64));
        entity.setBizId(MessageContextSupport.truncate(MessageContextSupport.trimToNull(bizId), 64));
        entity.setTraceId(MessageContextSupport.truncate(MessageContextSupport.trimToNull(traceId), 64));
        entity.setCreateBy(MessageContextSupport.truncate(
                StringUtils.hasText(operator) ? operator : "SYSTEM", 64));
        entity.setCreateTime(now);
        entity.setUpdateTime(now);

        TenantContextHolder.runWithTenant(tenantId, () -> logMapper.insert(entity));
        return entity;
    }
}
