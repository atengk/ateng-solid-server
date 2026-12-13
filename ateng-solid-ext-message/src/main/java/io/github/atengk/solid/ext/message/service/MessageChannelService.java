package io.github.atengk.solid.ext.message.service;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper;
import com.baomidou.mybatisplus.core.toolkit.IdWorker;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import io.github.atengk.boot.core.code.CommonResultCode;
import io.github.atengk.boot.core.exception.BusinessException;
import io.github.atengk.boot.core.model.PageResult;
import io.github.atengk.boot.core.util.ValidatorUtil;
import io.github.atengk.boot.notification.channel.NotificationChannel;
import io.github.atengk.boot.notification.model.NotificationSendResult;
import io.github.atengk.boot.notification.model.Platform;
import io.github.atengk.boot.notification.model.TextMessage;
import io.github.atengk.boot.notification.template.NotificationOperations;
import io.github.atengk.solid.common.constant.SolidConstants;
import io.github.atengk.solid.common.properties.SolidTenantProperties;
import io.github.atengk.solid.common.spi.message.MessageChannelType;
import io.github.atengk.solid.ext.message.entity.ExtMessageChannel;
import io.github.atengk.solid.ext.message.entity.ExtMessageLog;
import io.github.atengk.solid.ext.message.entity.ExtMessageTemplate;
import io.github.atengk.solid.ext.message.enums.ExtMessageResultCode;
import io.github.atengk.solid.ext.message.enums.MessageLogStatus;
import io.github.atengk.solid.ext.message.enums.MessageReceiverType;
import io.github.atengk.solid.ext.message.mapper.ExtMessageChannelMapper;
import io.github.atengk.solid.ext.message.mapper.ExtMessageLogMapper;
import io.github.atengk.solid.ext.message.mapper.ExtMessageTemplateMapper;
import io.github.atengk.solid.ext.message.model.MessageChannelPublicConfig;
import io.github.atengk.solid.ext.message.model.MessageChannelSecretConfig;
import io.github.atengk.solid.ext.message.properties.SolidExtMessageProperties;
import io.github.atengk.solid.ext.message.request.MessageChannelCreateRequest;
import io.github.atengk.solid.ext.message.request.MessageChannelPageQuery;
import io.github.atengk.solid.ext.message.request.MessageChannelTestRequest;
import io.github.atengk.solid.ext.message.request.MessageChannelUpdateRequest;
import io.github.atengk.solid.ext.message.request.MessageStatusUpdateRequest;
import io.github.atengk.solid.ext.message.support.MailChannelClient;
import io.github.atengk.solid.ext.message.support.MessageChannelCodec;
import io.github.atengk.solid.ext.message.support.MessageChannelEvictPublisher;
import io.github.atengk.solid.ext.message.support.MessageContextSupport;
import io.github.atengk.solid.ext.message.support.SmsChannelClient;
import io.github.atengk.solid.ext.message.vo.MessageChannelDetailVO;
import io.github.atengk.solid.ext.message.vo.MessageChannelOptionVO;
import io.github.atengk.solid.ext.message.vo.MessageChannelPageItemVO;
import io.github.atengk.solid.ext.message.vo.MessageChannelTestResultVO;
import lombok.RequiredArgsConstructor;
import org.slf4j.MDC;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.util.CollectionUtils;
import org.springframework.util.StringUtils;

import java.time.Clock;
import java.time.Duration;
import java.time.LocalDateTime;
import java.util.Collections;
import java.util.List;
import java.util.Locale;
import java.util.Objects;

/**
 * 多通道消息渠道全生命周期治理核心服务（CRUD、双列加密与留空不改、互斥默认渠道、引用校验、热驱逐及连通性试发）。
 *
 * @author Ateng
 * @since 2026-12-13
 */
@RequiredArgsConstructor
public class MessageChannelService {

    private final ExtMessageChannelMapper extMessageChannelMapper;
    private final ExtMessageTemplateMapper extMessageTemplateMapper;
    private final ExtMessageLogMapper extMessageLogMapper;
    private final MessageChannelCodec channelCodec;
    private final MessageChannelEvictPublisher evictPublisher;
    private final SolidExtMessageProperties properties;
    private final ObjectProvider<SolidTenantProperties> tenantPropertiesProvider;
    private final ObjectProvider<NotificationOperations> notificationOperationsProvider;
    private final ObjectProvider<SmsChannelClient> smsChannelClientProvider;
    private final ObjectProvider<MailChannelClient> mailChannelClientProvider;
    private final Clock clock;

    /**
     * 分页查询当前工作租户下的消息渠道列表（绝对零明文凭据）。
     *
     * @param query 分页与筛选参数
     * @return 标准分页视图
     */
    public PageResult<MessageChannelPageItemVO> pageChannels(MessageChannelPageQuery query) {
        Long tenantId = requireEffectiveTenantId();
        MessageChannelPageQuery safeQuery = query != null ? query : new MessageChannelPageQuery();
        long current = Math.max(1L, safeQuery.getCurrent());
        long size = Math.min(100L, Math.max(1L, safeQuery.getSize()));

        LambdaQueryWrapper<ExtMessageChannel> wrapper = new LambdaQueryWrapper<>();
        wrapper.eq(ExtMessageChannel::getTenantId, tenantId);
        MessageContextSupport.applyContainsLike(wrapper, ExtMessageChannel::getChannelName, safeQuery.getChannelName());
        MessageContextSupport.applyContainsLike(wrapper, ExtMessageChannel::getChannelCode, safeQuery.getChannelCode());

        String channelType = MessageContextSupport.trimToNull(safeQuery.getChannelType());
        if (channelType != null) {
            MessageChannelType parsedType = MessageContextSupport.parseChannelTypeStrict(channelType);
            wrapper.eq(ExtMessageChannel::getChannelType, parsedType.name());
        }
        if (safeQuery.getStatus() != null) {
            wrapper.eq(ExtMessageChannel::getStatus, safeQuery.getStatus());
        }
        wrapper.orderByDesc(ExtMessageChannel::getIsDefault)
                .orderByDesc(ExtMessageChannel::getUpdateTime)
                .orderByDesc(ExtMessageChannel::getId);

        Page<ExtMessageChannel> page = extMessageChannelMapper.selectPage(new Page<>(current, size), wrapper);
        if (CollectionUtils.isEmpty(page.getRecords())) {
            return PageResult.empty(current, size);
        }
        return MessageContextSupport.toPageResult(page, channelCodec::toPageItemVO);
    }

    /**
     * 查询当前工作租户所有启用态渠道精简下拉选项（支持按通道类型过滤）。
     *
     * @param channelType 可选通道类型筛选
     * @return 启用渠道选项集合
     */
    public List<MessageChannelOptionVO> listChannelOptions(String channelType) {
        Long tenantId = requireEffectiveTenantId();
        LambdaQueryWrapper<ExtMessageChannel> wrapper = new LambdaQueryWrapper<>();
        wrapper.eq(ExtMessageChannel::getTenantId, tenantId)
                .eq(ExtMessageChannel::getStatus, 0);
        String trimmedType = MessageContextSupport.trimToNull(channelType);
        if (trimmedType != null) {
            MessageChannelType parsedType = MessageContextSupport.parseChannelTypeStrict(trimmedType);
            wrapper.eq(ExtMessageChannel::getChannelType, parsedType.name());
        }
        wrapper.orderByDesc(ExtMessageChannel::getIsDefault)
                .orderByAsc(ExtMessageChannel::getChannelName)
                .orderByAsc(ExtMessageChannel::getId);

        List<ExtMessageChannel> list = extMessageChannelMapper.selectList(wrapper);
        if (CollectionUtils.isEmpty(list)) {
            return Collections.emptyList();
        }
        return list.stream().map(channelCodec::toOptionVO).toList();
    }

    /**
     * 查询单个渠道详情（含公开配置与只读脱敏凭据状态摘要）。
     *
     * @param id 渠道主键
     * @return 渠道详情视图
     */
    public MessageChannelDetailVO getChannelDetail(Long id) {
        Long tenantId = requireEffectiveTenantId();
        ExtMessageChannel entity = requireOwnedChannel(tenantId, id);
        return channelCodec.toDetailVO(entity);
    }

    /**
     * 新增消息渠道（校验编码唯一性、双列配置合法性、SSRF 守卫、平台共享资格与同类型默认互斥）。
     *
     * @param request 新增渠道请求
     * @return 新建后的渠道详情视图
     */
    @Transactional(rollbackFor = Exception.class)
    public MessageChannelDetailVO createChannel(MessageChannelCreateRequest request) {
        Long tenantId = requireEffectiveTenantId();
        String channelCode = channelCodec.validateAndNormalizeChannelCode(request.getChannelCode());
        MessageChannelType channelType = MessageContextSupport.parseChannelTypeStrict(request.getChannelType());
        int platformShared = normalizeFlag(request.getPlatformShared());
        validatePlatformSharedAllowed(tenantId, channelType, platformShared);

        assertChannelCodeUnique(tenantId, channelCode);

        MessageChannelCodec.ValidatedChannelConfig validated = channelCodec.normalizeAndValidate(
                channelType,
                request.getProviderCode(),
                request.getPublicConfig(),
                request.getSecretConfig()
        );

        int isDefault = normalizeFlag(request.getIsDefault());
        if (isDefault == 1) {
            clearExistingDefaultChannel(tenantId, channelType.name(), null);
        }

        ExtMessageChannel entity = new ExtMessageChannel();
        entity.setTenantId(tenantId);
        entity.setChannelName(requireTrimmed(request.getChannelName(), "渠道名称不能为空"));
        entity.setChannelCode(channelCode);
        entity.setChannelType(channelType.name());
        entity.setProviderCode(validated.providerCode());
        entity.setPublicConfigJson(channelCodec.serializePublicConfig(validated.publicConfig()));
        entity.setSecretConfigJson(channelCodec.serializeSecretConfig(validated.secretConfig()));
        entity.setIsDefault(isDefault);
        entity.setPlatformShared(platformShared);
        entity.setStatus(normalizeFlag(request.getStatus()));
        entity.setRemark(MessageContextSupport.trimToNull(request.getRemark()));

        try {
            extMessageChannelMapper.insert(entity);
        } catch (DuplicateKeyException ex) {
            throw new BusinessException(
                    ExtMessageResultCode.MESSAGE_CHANNEL_CODE_EXISTS,
                    "渠道编码已存在: " + channelCode,
                    ex
            );
        }

        ExtMessageChannel saved = requireOwnedChannel(tenantId, entity.getId());
        return channelCodec.toDetailVO(saved);
    }

    /**
     * 编辑消息渠道（锁定 {@code channelCode} 与 {@code channelType} 不可变更；凭据留空不变并支持显式清除；事务提交后集群驱逐）。
     *
     * @param id      渠道主键
     * @param request 编辑渠道请求
     * @return 更新后的渠道详情视图
     */
    @Transactional(rollbackFor = Exception.class)
    public MessageChannelDetailVO updateChannel(Long id, MessageChannelUpdateRequest request) {
        Long tenantId = requireEffectiveTenantId();
        ExtMessageChannel entity = requireOwnedChannel(tenantId, id);
        assertExpectedVersion(entity, request.getVersion());

        String requestedCode = MessageContextSupport.trimToNull(request.getChannelCode());
        if (requestedCode != null && !requestedCode.equals(entity.getChannelCode())) {
            throw new BusinessException(
                    ExtMessageResultCode.MESSAGE_CHANNEL_CONFIG_INVALID,
                    "渠道编码创建后不允许修改"
            );
        }
        String requestedType = MessageContextSupport.trimToNull(request.getChannelType());
        if (requestedType != null && !requestedType.equalsIgnoreCase(entity.getChannelType())) {
            throw new BusinessException(
                    ExtMessageResultCode.MESSAGE_CHANNEL_CONFIG_INVALID,
                    "通道类型创建后不允许修改"
            );
        }

        MessageChannelType channelType = MessageContextSupport.parseChannelTypeStrict(entity.getChannelType());
        int platformShared = normalizeFlag(request.getPlatformShared());
        validatePlatformSharedAllowed(tenantId, channelType, platformShared);

        MessageChannelSecretConfig existingSecrets = channelCodec.deserializeSecretConfig(entity.getSecretConfigJson());
        MessageChannelSecretConfig mergedSecrets = channelCodec.mergeSecrets(
                existingSecrets,
                request.getSecretConfig(),
                request.isClearWebhookSecret(),
                request.isClearAccessKeySecret(),
                request.isClearPassword(),
                request.isClearAccessToken()
        );

        MessageChannelCodec.ValidatedChannelConfig validated = channelCodec.normalizeAndValidate(
                channelType,
                request.getProviderCode(),
                request.getPublicConfig(),
                mergedSecrets
        );

        int isDefault = normalizeFlag(request.getIsDefault());
        if (isDefault == 1) {
            clearExistingDefaultChannel(tenantId, channelType.name(), entity.getId());
        }

        entity.setChannelName(requireTrimmed(request.getChannelName(), "渠道名称不能为空"));
        entity.setProviderCode(validated.providerCode());
        entity.setPublicConfigJson(channelCodec.serializePublicConfig(validated.publicConfig()));
        entity.setSecretConfigJson(channelCodec.serializeSecretConfig(validated.secretConfig()));
        entity.setIsDefault(isDefault);
        entity.setPlatformShared(platformShared);
        entity.setRemark(MessageContextSupport.trimToNull(request.getRemark()));

        updateWithOptimisticLock(entity);
        evictPublisher.publishEvictAfterCommit(entity.getTenantId(), entity.getChannelCode(), channelType);
        return channelCodec.toDetailVO(requireOwnedChannel(tenantId, id));
    }

    /**
     * 切换消息渠道启用/停用状态并在事务提交后广播热驱逐。
     *
     * @param id      渠道主键
     * @param request 目标状态请求
     * @return 更新后的渠道详情视图
     */
    @Transactional(rollbackFor = Exception.class)
    public MessageChannelDetailVO updateChannelStatus(Long id, MessageStatusUpdateRequest request) {
        Long tenantId = requireEffectiveTenantId();
        ExtMessageChannel entity = requireOwnedChannel(tenantId, id);
        int targetStatus = normalizeFlag(request.getStatus());

        if (!Objects.equals(entity.getStatus(), targetStatus)) {
            entity.setStatus(targetStatus);
            updateWithOptimisticLock(entity);
            MessageChannelType channelType = MessageContextSupport.parseChannelTypeStrict(entity.getChannelType());
            evictPublisher.publishEvictAfterCommit(entity.getTenantId(), entity.getChannelCode(), channelType);
        }
        return channelCodec.toDetailVO(requireOwnedChannel(tenantId, id));
    }

    /**
     * 逻辑删除消息渠道；若仍存在未删除模板绑定该渠道则抛出 {@code 118005} 阻断删除。
     *
     * @param id 渠道主键
     */
    @Transactional(rollbackFor = Exception.class)
    public void deleteChannel(Long id) {
        Long tenantId = requireEffectiveTenantId();
        ExtMessageChannel entity = requireOwnedChannel(tenantId, id);

        Long bindingCount = extMessageTemplateMapper.selectCount(
                new LambdaQueryWrapper<ExtMessageTemplate>()
                        .eq(ExtMessageTemplate::getTenantId, tenantId)
                        .eq(ExtMessageTemplate::getChannelId, id)
        );
        if (bindingCount != null && bindingCount > 0L) {
            throw new BusinessException(
                    ExtMessageResultCode.MESSAGE_CHANNEL_IN_USE,
                    "当前渠道仍被 " + bindingCount + " 个消息模板绑定，请先解除绑定后再删除"
            );
        }

        extMessageChannelMapper.deleteById(entity.getId());
        MessageChannelType channelType = MessageContextSupport.parseChannelTypeStrict(entity.getChannelType());
        evictPublisher.publishEvictAfterCommit(entity.getTenantId(), entity.getChannelCode(), channelType);
    }

    /**
     * 执行消息渠道连通性探测或直发测试，强制禁 {@code @all} 并写入 {@code ext_message_log(is_test=1, retryable=0)}。
     *
     * @param request 渠道测试请求（支持传 {@code channelId} 合并库内加密凭据或未保存表单配置直测）
     * @return 即时连通性测试结果视图
     */
    public MessageChannelTestResultVO testChannel(MessageChannelTestRequest request) {
        Long tenantId = requireEffectiveTenantId();
        if (request == null) {
            throw new BusinessException(ExtMessageResultCode.MESSAGE_CHANNEL_CONFIG_INVALID, "测试请求不能为空");
        }

        ExtMessageChannel storedChannel = null;
        if (request.getChannelId() != null) {
            storedChannel = requireOwnedChannel(tenantId, request.getChannelId());
        }

        String requestedType = MessageContextSupport.trimToNull(request.getChannelType());
        MessageChannelType channelType;
        if (storedChannel != null) {
            channelType = MessageContextSupport.parseChannelTypeStrict(storedChannel.getChannelType());
            if (requestedType != null && !requestedType.equalsIgnoreCase(channelType.name())) {
                throw new BusinessException(
                        ExtMessageResultCode.MESSAGE_CHANNEL_CONFIG_INVALID,
                        "测试通道类型与已选渠道类型不一致"
                );
            }
        } else {
            channelType = MessageContextSupport.parseChannelTypeStrict(requestedType);
        }

        MessageChannelPublicConfig effectivePublic = request.getPublicConfig() != null
                ? request.getPublicConfig()
                : (storedChannel != null
                        ? channelCodec.deserializePublicConfig(storedChannel.getPublicConfigJson())
                        : new MessageChannelPublicConfig());

        MessageChannelSecretConfig baseSecrets = storedChannel != null
                ? channelCodec.deserializeSecretConfig(storedChannel.getSecretConfigJson())
                : new MessageChannelSecretConfig();
        MessageChannelSecretConfig effectiveSecrets = channelCodec.mergeSecrets(
                baseSecrets, request.getSecretConfig(), false, false, false, false);

        String effectiveProviderCode = MessageContextSupport.trimToNull(request.getProviderCode());
        if (effectiveProviderCode == null && storedChannel != null) {
            effectiveProviderCode = storedChannel.getProviderCode();
        }

        MessageChannelCodec.ValidatedChannelConfig validated = channelCodec.normalizeAndValidate(
                channelType,
                effectiveProviderCode,
                effectivePublic,
                effectiveSecrets
        );

        String logicalName = storedChannel != null
                ? MessageContextSupport.buildLogicalChannelName(storedChannel.getTenantId(), storedChannel.getChannelCode())
                : "extmsg:t" + tenantId + ":__unsaved_test__";

        return executeAndRecordTest(tenantId, storedChannel, channelType, logicalName, validated, request);
    }

    private MessageChannelTestResultVO executeAndRecordTest(
            Long tenantId,
            ExtMessageChannel storedChannel,
            MessageChannelType channelType,
            String logicalName,
            MessageChannelCodec.ValidatedChannelConfig validated,
            MessageChannelTestRequest request
    ) {
        String testReceiver = MessageContextSupport.trimToNull(request.getTestReceiver());
        String subject = resolveTestSubject(channelType, request);
        String content = resolveTestContent(request);

        MessageReceiverType receiverType;
        String receiverMasked;
        if (MessageContextSupport.isRobotChannel(channelType)) {
            receiverType = MessageReceiverType.ROBOT;
            receiverMasked = storedChannel != null
                    ? MessageContextSupport.maskReceiver(MessageReceiverType.ROBOT, storedChannel.getChannelName())
                    : "未保存群机器人测试";
        } else if (channelType == MessageChannelType.SMS) {
            if (testReceiver == null || !ValidatorUtil.isMobile(testReceiver)) {
                throw new BusinessException(ExtMessageResultCode.MESSAGE_RECEIVER_INVALID, "测试短信必须填写合法手机号码");
            }
            String providerTemplateId = MessageContextSupport.trimToNull(request.getProviderTemplateId());
            if (providerTemplateId == null) {
                providerTemplateId = MessageContextSupport.trimToNull(validated.publicConfig().getDefaultTemplateId());
            }
            if (providerTemplateId == null) {
                throw new BusinessException(
                        ExtMessageResultCode.MESSAGE_CHANNEL_CONFIG_INVALID,
                        "测试短信必须指定厂商审核模板 ID 或预设渠道默认模板 ID"
                );
            }
            receiverType = MessageReceiverType.PHONE;
            receiverMasked = MessageContextSupport.maskReceiver(MessageReceiverType.PHONE, testReceiver);
        } else {
            if (testReceiver != null && !ValidatorUtil.isEmail(testReceiver)) {
                throw new BusinessException(ExtMessageResultCode.MESSAGE_RECEIVER_INVALID, "测试收件邮箱格式不合法");
            }
            receiverType = MessageReceiverType.EMAIL;
            receiverMasked = testReceiver != null
                    ? MessageContextSupport.maskReceiver(MessageReceiverType.EMAIL, testReceiver)
                    : "SMTP 连通性探针";
        }

        long startNanos = System.nanoTime();
        SmsChannelClient.ChannelDeliveryOutcome outcome;
        if (MessageContextSupport.isRobotChannel(channelType)) {
            outcome = sendRobotTest(logicalName, channelType, validated.publicConfig(), validated.secretConfig(), content);
        } else if (channelType == MessageChannelType.SMS) {
            SmsChannelClient smsClient = smsChannelClientProvider.getIfAvailable();
            if (smsClient == null) {
                outcome = new SmsChannelClient.ChannelDeliveryOutcome(
                        false,
                        null,
                        String.valueOf(ExtMessageResultCode.MESSAGE_DELIVERY_FAILED.getCode()),
                        "短信底座未装配，无法发起测试短信"
                );
            } else {
                outcome = smsClient.sendTestSms(
                        logicalName,
                        storedChannel,
                        validated.publicConfig(),
                        validated.secretConfig(),
                        testReceiver,
                        request.getProviderTemplateId(),
                        request.getVariables()
                );
            }
        } else {
            MailChannelClient mailClient = mailChannelClientProvider.getIfAvailable();
            if (mailClient == null) {
                outcome = new SmsChannelClient.ChannelDeliveryOutcome(
                        false,
                        null,
                        String.valueOf(ExtMessageResultCode.MESSAGE_DELIVERY_FAILED.getCode()),
                        "邮件底座未装配，无法发起 SMTP 测试"
                );
            } else {
                outcome = mailClient.testConnectionOrSend(
                        logicalName,
                        storedChannel,
                        validated.publicConfig(),
                        validated.secretConfig(),
                        testReceiver,
                        subject,
                        content
                );
            }
        }

        long durationMs = Math.max(0L, (System.nanoTime() - startNanos) / 1_000_000L);
        long logId = IdWorker.getId();
        LocalDateTime now = LocalDateTime.now(clock);

        ExtMessageLog logEntity = new ExtMessageLog();
        logEntity.setId(logId);
        logEntity.setTenantId(tenantId);
        logEntity.setBatchId("test-" + logId);
        logEntity.setRootLogId(logId);
        logEntity.setChannelId(storedChannel != null ? storedChannel.getId() : null);
        logEntity.setChannelCode(storedChannel != null ? storedChannel.getChannelCode() : null);
        logEntity.setChannelTenantId(storedChannel != null ? storedChannel.getTenantId() : tenantId);
        logEntity.setChannelType(channelType.name());
        logEntity.setTemplateId(request.getTemplateId());
        logEntity.setReceiverType(receiverType.name());
        logEntity.setReceiverMasked(receiverMasked);
        logEntity.setReceiverEncrypted(null);
        logEntity.setRenderedSubject(MessageContextSupport.truncate(subject, 255));
        logEntity.setRenderedSnippet(buildTestSnippet(channelType, testReceiver, content, validated.publicConfig()));
        logEntity.setResendPayloadJson(null);
        logEntity.setStatus(outcome.success() ? MessageLogStatus.SUCCESS.name() : MessageLogStatus.FAILED.name());
        logEntity.setErrorCode(outcome.success() ? null : outcome.errorCode());
        logEntity.setErrorMessage(outcome.success() ? null : MessageContextSupport.sanitizeErrorMessage(outcome.errorMessage()));
        logEntity.setProviderMsgId(MessageContextSupport.truncate(outcome.providerMsgId(), 128));
        logEntity.setDurationMs(durationMs);
        logEntity.setIsTest(1);
        logEntity.setRetryable(0);
        logEntity.setRetryCount(0);
        logEntity.setRetryResolved(0);
        logEntity.setBizType("CHANNEL_TEST");
        logEntity.setTraceId(MessageContextSupport.truncate(MessageContextSupport.trimToNull(MDC.get("traceId")), 64));
        logEntity.setCreateBy(MessageContextSupport.currentOperatorUsername());
        logEntity.setCreateTime(now);
        logEntity.setUpdateTime(now);

        extMessageLogMapper.insert(logEntity);

        return MessageChannelTestResultVO.builder()
                .logId(logId)
                .success(outcome.success())
                .providerMsgId(logEntity.getProviderMsgId())
                .errorCode(logEntity.getErrorCode())
                .errorMessage(outcome.success() ? "连通性测试成功" : logEntity.getErrorMessage())
                .durationMs(durationMs)
                .build();
    }

    private SmsChannelClient.ChannelDeliveryOutcome sendRobotTest(
            String logicalName,
            MessageChannelType channelType,
            MessageChannelPublicConfig pub,
            MessageChannelSecretConfig sec,
            String content
    ) {
        NotificationOperations operations = notificationOperationsProvider.getIfAvailable();
        if (operations == null) {
            return new SmsChannelClient.ChannelDeliveryOutcome(
                    false,
                    null,
                    String.valueOf(ExtMessageResultCode.MESSAGE_DELIVERY_FAILED.getCode()),
                    "协同通知底座未装配，请检查 ateng.boot.notification.enabled 配置"
            );
        }

        Platform platform = Platform.fromCode(channelType.name());
        NotificationChannel.NotificationChannelBuilder builder = NotificationChannel.builder()
                .name(logicalName)
                .platform(platform)
                .webhook(sec.getWebhookUrl())
                .secret(channelType == MessageChannelType.WECOM ? null : sec.getWebhookSecret());
        if (pub.getPermitsPerMinute() != null) {
            builder.permitsPerMinute(pub.getPermitsPerMinute());
        }
        if (pub.getBurstPermitsPerSecond() != null) {
            builder.burstPermitsPerSecond(pub.getBurstPermitsPerSecond());
        }
        if (pub.getConnectTimeoutMs() != null) {
            builder.connectTimeout(Duration.ofMillis(pub.getConnectTimeoutMs()));
        }
        if (pub.getReadTimeoutMs() != null) {
            builder.readTimeout(Duration.ofMillis(pub.getReadTimeoutMs()));
        }

        try {
            NotificationSendResult result = operations.send(builder.build(), TextMessage.of(content));
            if (result != null && result.isSuccess()) {
                return new SmsChannelClient.ChannelDeliveryOutcome(true, result.getMessageId(), null, null);
            }
            return new SmsChannelClient.ChannelDeliveryOutcome(
                    false,
                    result != null ? result.getMessageId() : null,
                    String.valueOf(ExtMessageResultCode.MESSAGE_DELIVERY_FAILED.getCode()),
                    result != null
                            ? MessageContextSupport.sanitizeErrorMessage(result.getErrorMessage())
                            : "群机器人网关返回空结果"
            );
        } catch (Throwable ex) {
            return new SmsChannelClient.ChannelDeliveryOutcome(
                    false,
                    null,
                    String.valueOf(ExtMessageResultCode.MESSAGE_DELIVERY_FAILED.getCode()),
                    MessageContextSupport.sanitizeErrorMessage(ex.getMessage())
            );
        }
    }

    private String resolveTestSubject(MessageChannelType channelType, MessageChannelTestRequest request) {
        String custom = MessageContextSupport.trimToNull(request.getTestSubject());
        if (custom != null) {
            return custom;
        }
        return switch (channelType) {
            case EMAIL -> "消息中心 SMTP 连通性测试";
            case SMS -> "消息中心短信渠道测试";
            default -> "消息中心群机器人连通性测试";
        };
    }

    private String resolveTestContent(MessageChannelTestRequest request) {
        String custom = MessageContextSupport.trimToNull(request.getTestContent());
        if (custom != null) {
            return custom;
        }
        return "【Ateng Solid 消息中心】这是一条通道连通性测试消息（测试发送已禁用全员提及）。";
    }

    private String buildTestSnippet(
            MessageChannelType channelType,
            String testReceiver,
            String content,
            MessageChannelPublicConfig pub
    ) {
        int maxChars = Math.max(256, properties.getRenderedSnippetMaxChars());
        if (channelType == MessageChannelType.SMS) {
            String tpl = StringUtils.hasText(pub.getDefaultTemplateId()) ? pub.getDefaultTemplateId() : "指定厂商模板";
            return MessageContextSupport.truncate("短信测试发送 [模板=" + tpl + "]", maxChars);
        }
        if (channelType == MessageChannelType.EMAIL && testReceiver == null) {
            return MessageContextSupport.truncate("SMTP 握手连通性探针 [" + pub.getHost() + ":" + pub.getPort() + "]", maxChars);
        }
        return MessageContextSupport.truncate(content, maxChars);
    }

    private Long requireEffectiveTenantId() {
        return MessageContextSupport.requireEffectiveTenantId(tenantPropertiesProvider.getIfAvailable());
    }

    private ExtMessageChannel requireOwnedChannel(Long tenantId, Long id) {
        if (id == null) {
            throw new BusinessException(ExtMessageResultCode.MESSAGE_CHANNEL_NOT_FOUND);
        }
        ExtMessageChannel entity = extMessageChannelMapper.selectOne(
                new LambdaQueryWrapper<ExtMessageChannel>()
                        .eq(ExtMessageChannel::getTenantId, tenantId)
                        .eq(ExtMessageChannel::getId, id)
        );
        if (entity == null) {
            throw new BusinessException(ExtMessageResultCode.MESSAGE_CHANNEL_NOT_FOUND);
        }
        return entity;
    }

    private void assertChannelCodeUnique(Long tenantId, String channelCode) {
        Long count = extMessageChannelMapper.selectCount(
                new LambdaQueryWrapper<ExtMessageChannel>()
                        .eq(ExtMessageChannel::getTenantId, tenantId)
                        .eq(ExtMessageChannel::getChannelCode, channelCode)
        );
        if (count != null && count > 0L) {
            throw new BusinessException(
                    ExtMessageResultCode.MESSAGE_CHANNEL_CODE_EXISTS,
                    "渠道编码已存在: " + channelCode
            );
        }
    }

    private void clearExistingDefaultChannel(Long tenantId, String channelType, Long excludeId) {
        LambdaUpdateWrapper<ExtMessageChannel> updateWrapper = new LambdaUpdateWrapper<ExtMessageChannel>()
                .eq(ExtMessageChannel::getTenantId, tenantId)
                .eq(ExtMessageChannel::getChannelType, channelType)
                .eq(ExtMessageChannel::getIsDefault, 1)
                .set(ExtMessageChannel::getIsDefault, 0);
        if (excludeId != null) {
            updateWrapper.ne(ExtMessageChannel::getId, excludeId);
        }
        extMessageChannelMapper.update(null, updateWrapper);
    }

    private static void validatePlatformSharedAllowed(
            Long tenantId,
            MessageChannelType channelType,
            int platformShared
    ) {
        if (platformShared != 1) {
            return;
        }
        boolean isPlatformTenant = Objects.equals(tenantId, SolidConstants.PLATFORM_TENANT_ID);
        boolean isAllowedType = channelType == MessageChannelType.SMS || channelType == MessageChannelType.EMAIL;
        if (!isPlatformTenant || !isAllowedType) {
            throw new BusinessException(
                    ExtMessageResultCode.MESSAGE_CHANNEL_SHARE_FORBIDDEN,
                    "仅平台默认租户（tenant_id = 0）下的 SMS 或 EMAIL 渠道允许开启平台共享兜底"
            );
        }
    }

    private void updateWithOptimisticLock(ExtMessageChannel entity) {
        int affected = extMessageChannelMapper.updateById(entity);
        if (affected == 0) {
            throw new BusinessException(CommonResultCode.CONFLICT, "渠道已被其他操作修改，请刷新后重试");
        }
    }

    private static void assertExpectedVersion(ExtMessageChannel entity, Integer expectedVersion) {
        if (expectedVersion != null && !Objects.equals(entity.getVersion(), expectedVersion)) {
            throw new BusinessException(CommonResultCode.CONFLICT, "渠道已被其他操作修改，请刷新后重试");
        }
    }

    private static int normalizeFlag(Integer value) {
        return value != null && value == 1 ? 1 : 0;
    }

    private static String requireTrimmed(String raw, String message) {
        String trimmed = MessageContextSupport.trimToNull(raw);
        if (trimmed == null) {
            throw new BusinessException(ExtMessageResultCode.MESSAGE_CHANNEL_CONFIG_INVALID, message);
        }
        return trimmed;
    }
}
