package io.github.atengk.solid.ext.message.service;

import io.github.atengk.boot.core.context.TenantContextHolder;
import io.github.atengk.boot.core.context.UserContextHolder;
import io.github.atengk.boot.core.exception.BusinessException;
import io.github.atengk.boot.notification.template.NotificationOperations;
import io.github.atengk.boot.sms.guard.InMemoryDailyBudgetBreaker;
import io.github.atengk.boot.sms.properties.SmsGuardProperties;
import io.github.atengk.solid.common.spi.message.MessageSendCommand;
import io.github.atengk.solid.common.spi.message.MessageSendResult;
import io.github.atengk.solid.common.spi.message.MessageSendStatus;
import io.github.atengk.solid.ext.message.entity.ExtMessageChannel;
import io.github.atengk.solid.ext.message.entity.ExtMessageLog;
import io.github.atengk.solid.ext.message.entity.ExtMessageTemplate;
import io.github.atengk.solid.ext.message.enums.ExtMessageResultCode;
import io.github.atengk.solid.ext.message.enums.MessageLogStatus;
import io.github.atengk.solid.ext.message.mapper.ExtMessageChannelMapper;
import io.github.atengk.solid.ext.message.mapper.ExtMessageLogMapper;
import io.github.atengk.solid.ext.message.mapper.ExtMessageTemplateMapper;
import io.github.atengk.solid.ext.message.model.MessageChannelPublicConfig;
import io.github.atengk.solid.ext.message.model.MessageChannelSecretConfig;
import io.github.atengk.solid.ext.message.properties.SolidExtMessageProperties;
import io.github.atengk.solid.ext.message.support.MailChannelClient;
import io.github.atengk.solid.ext.message.support.MessageChannelCodec;
import io.github.atengk.solid.ext.message.support.MessageDeliveryExecutor;
import io.github.atengk.solid.ext.message.support.MessageTemplateRenderEngine;
import io.github.atengk.solid.ext.message.support.MessageWebhookSecurityGuard;
import io.github.atengk.solid.ext.message.support.SmsChannelClient;
import io.github.atengk.solid.ext.message.support.SmsChannelFoundationAdapter;
import io.github.atengk.solid.ext.message.vo.MessageLogDetailVO;
import io.github.atengk.solid.system.api.dto.UserContactAddressDTO;
import io.github.atengk.solid.system.api.service.RemoteRecipientService;
import io.github.atengk.solid.system.api.service.RemoteTenantService;
import io.github.atengk.solid.system.api.service.RemoteUserService;
import com.baomidou.mybatisplus.core.MybatisConfiguration;
import com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper;
import com.baomidou.mybatisplus.core.metadata.TableInfoHelper;
import org.apache.ibatis.builder.MapperBuilderAssistant;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.slf4j.MDC;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.mock.env.MockEnvironment;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.TransactionStatus;
import org.springframework.transaction.support.AbstractPlatformTransactionManager;
import org.springframework.transaction.support.DefaultTransactionStatus;
import org.springframework.transaction.support.TransactionTemplate;

import java.net.InetAddress;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * 多通道发信引擎（平台共享兜底、归属锁定、批量用户容错、日预算熔断、异步快照、事务提交后发送）与根行 CAS 不可变重发单元测试。
 *
 * @author Ateng
 * @since 2026-12-13
 */
class ExtMessageSendAndResendServiceTest {

    private static final Clock FIXED_CLOCK = Clock.fixed(Instant.parse("2026-12-13T10:00:00Z"), ZoneOffset.UTC);

    @BeforeAll
    static void initTableInfo() {
        MapperBuilderAssistant assistant = new MapperBuilderAssistant(new MybatisConfiguration(), "");
        TableInfoHelper.initTableInfo(assistant, ExtMessageChannel.class);
        TableInfoHelper.initTableInfo(assistant, ExtMessageTemplate.class);
        TableInfoHelper.initTableInfo(assistant, ExtMessageLog.class);
    }

    @AfterEach
    void tearDown() {
        TenantContextHolder.clear();
        UserContextHolder.clear();
        MDC.clear();
    }

    @Test
    @DisplayName("非平台租户回落平台共享渠道仅限 SMS/EMAIL 且绝不放行群机器人；SMS 自建模板路由平台渠道抛出 118018")
    void shouldEnforcePlatformFallbackAndSmsOwnershipLock() {
        SolidExtMessageProperties props = new SolidExtMessageProperties();
        props.setAllowPlatformFallback(true);
        MessageChannelCodec codec = createCodec(props);

        ExtMessageChannelMapper channelMapper = mock(ExtMessageChannelMapper.class);
        ExtMessageTemplateMapper templateMapper = mock(ExtMessageTemplateMapper.class);
        ExtMessageLogMapper logMapper = mock(ExtMessageLogMapper.class);
        RemoteTenantService remoteTenantService = mock(RemoteTenantService.class);
        when(remoteTenantService.isTenantAvailable(100L)).thenReturn(true);

        SmsChannelClient smsClient = mock(SmsChannelClient.class);
        when(smsClient.sendSms(any(), any(), any(), any(), any(), any(), any()))
                .thenReturn(new SmsChannelClient.ChannelDeliveryOutcome(true, "sms-biz-1", null, null));

        ExtMessageSendService sendService = createSendService(
                props, codec, channelMapper, templateMapper, logMapper,
                remoteTenantService, null, null, smsClient, null, null);

        // 1. 群机器人渠道绝不回落平台（即使 allowPlatformFallback=true）
        ExtMessageTemplate robotTemplate = buildTemplate(1L, 100L, "wecom_tpl", "WECOM", "TEXT", 0, 0);
        when(templateMapper.selectOne(any())).thenReturn(robotTemplate);
        when(channelMapper.selectOne(any())).thenReturn(null);

        assertThatThrownBy(() -> sendService.send(new MessageSendCommand(
                100L, "wecom_tpl", null, List.of(), List.of(), Map.of(), null, null, List.of(), List.of(), false)))
                .isInstanceOf(BusinessException.class)
                .extracting(ex -> ((BusinessException) ex).getCode())
                .isEqualTo(ExtMessageResultCode.MESSAGE_PLATFORM_FALLBACK_UNAVAILABLE.getCode());

        // 2. 业务租户自建短信模板路由至平台共享 SMS 渠道时阻断 118018
        ExtMessageTemplate tenantSmsTpl = buildTemplate(2L, 100L, "tenant_sms", "SMS", "TEXT", 0, 0);
        ExtMessageChannel platformSmsChannel = buildSmsChannel(20L, 0L, "plat_sms", 1, 1, codec, 0L);
        when(templateMapper.selectOne(any())).thenReturn(tenantSmsTpl);
        when(channelMapper.selectOne(any())).thenReturn(null, platformSmsChannel);
        when(channelMapper.selectCount(any())).thenReturn(0L);

        assertThatThrownBy(() -> sendService.send(new MessageSendCommand(
                100L, "tenant_sms", null, List.of("13800138000"), List.of(), Map.of(), null, null, List.of(), List.of(), false)))
                .isInstanceOf(BusinessException.class)
                .extracting(ex -> ((BusinessException) ex).getCode())
                .isEqualTo(ExtMessageResultCode.MESSAGE_SMS_TEMPLATE_CHANNEL_MISMATCH.getCode());

        // 3. 平台共享 SMS 模板 + 无自有 SMS 渠道 + 租户可用 -> 成功兜底发送并记入发起租户 100L
        ExtMessageTemplate platSmsTpl = buildTemplate(3L, 0L, "plat_sms_tpl", "SMS", "TEXT", 1, 0);
        when(templateMapper.selectOne(any())).thenReturn(null, platSmsTpl);
        when(channelMapper.selectOne(any())).thenReturn(null, platformSmsChannel);
        when(channelMapper.selectCount(any())).thenReturn(0L);

        List<ExtMessageLog> insertedLogs = new ArrayList<>();
        when(logMapper.insert(any(ExtMessageLog.class))).thenAnswer(inv -> {
            ExtMessageLog log = inv.getArgument(0);
            insertedLogs.add(log);
            return 1;
        });

        MessageSendResult result = sendService.send(new MessageSendCommand(
                100L, "plat_sms_tpl", null, List.of("13800138000"), List.of(), Map.of(), "ORDER", "O1", List.of(), List.of(), false));

        assertThat(result.status()).isEqualTo(MessageSendStatus.SUCCESS);
        assertThat(insertedLogs).hasSize(1);
        assertThat(insertedLogs.get(0).getTenantId()).isEqualTo(100L);
        assertThat(insertedLogs.get(0).getChannelTenantId()).isEqualTo(0L);
        assertThat(insertedLogs.get(0).getReceiverEncrypted()).isNull();
        assertThat(insertedLogs.get(0).getResendPayloadJson()).isNull();
    }

    @Test
    @DisplayName("内部用户缺手机号仅记单条不可重发 FAILED(retryable=0) 且不阻断同批其他合法目标；超 100 目标抛 118016")
    void shouldIsolateUnresolvableUsersAndRejectOversizedBatch() {
        SolidExtMessageProperties props = new SolidExtMessageProperties();
        MessageChannelCodec codec = createCodec(props);

        ExtMessageChannelMapper channelMapper = mock(ExtMessageChannelMapper.class);
        ExtMessageTemplateMapper templateMapper = mock(ExtMessageTemplateMapper.class);
        ExtMessageLogMapper logMapper = mock(ExtMessageLogMapper.class);
        RemoteUserService remoteUserService = mock(RemoteUserService.class);
        SmsChannelClient smsClient = mock(SmsChannelClient.class);

        ExtMessageTemplate smsTpl = buildTemplate(1L, 100L, "batch_sms", "SMS", "TEXT", 0, 0);
        ExtMessageChannel smsChannel = buildSmsChannel(11L, 100L, "sms_100", 1, 0, codec, 0L);

        when(templateMapper.selectOne(any())).thenReturn(smsTpl);
        when(channelMapper.selectOne(any())).thenReturn(smsChannel);
        when(remoteUserService.listContactAddresses(100L, List.of(1001L, 1002L)))
                .thenReturn(List.of(
                        new UserContactAddressDTO(1001L, "u1", "张三", "13900139001", null),
                        new UserContactAddressDTO(1002L, "u2", "李四", null, "lisi@example.com")
                ));
        when(smsClient.sendSms(any(), any(), any(), any(), any(), any(), any()))
                .thenReturn(new SmsChannelClient.ChannelDeliveryOutcome(true, "ok-1", null, null));

        List<ExtMessageLog> saved = new ArrayList<>();
        when(logMapper.insert(any(ExtMessageLog.class))).thenAnswer(inv -> {
            ExtMessageLog entity = inv.getArgument(0);
            saved.add(entity);
            return 1;
        });

        ExtMessageSendService sendService = createSendService(
                props, codec, channelMapper, templateMapper, logMapper,
                null, null, remoteUserService, smsClient, null, null);

        MessageSendResult result = sendService.send(new MessageSendCommand(
                100L, "batch_sms", null,
                List.of("13800138000"),
                List.of(1001L, 1002L),
                Map.of(), null, null, List.of(), List.of(), false
        ));

        assertThat(result.status()).isEqualTo(MessageSendStatus.PARTIAL_SUCCESS);
        assertThat(result.totalCount()).isEqualTo(3);
        assertThat(result.successCount()).isEqualTo(2);
        assertThat(result.failedCount()).isEqualTo(1);

        ExtMessageLog failedUserRow = saved.stream()
                .filter(l -> MessageLogStatus.FAILED.name().equals(l.getStatus()))
                .findFirst()
                .orElseThrow();
        assertThat(failedUserRow.getReceiverUserId()).isEqualTo(1002L);
        assertThat(failedUserRow.getRetryable()).isZero();
        assertThat(failedUserRow.getReceiverEncrypted()).isNull();
        assertThat(failedUserRow.getResendPayloadJson()).isNull();

        List<String> tooManyReceivers = new ArrayList<>();
        for (int i = 0; i < 101; i++) {
            tooManyReceivers.add(String.format("1380013%04d", i));
        }
        assertThatThrownBy(() -> sendService.send(new MessageSendCommand(
                100L, "batch_sms", null, tooManyReceivers, List.of(), Map.of(), null, null, List.of(), List.of(), false)))
                .isInstanceOf(BusinessException.class)
                .extracting(ex -> ((BusinessException) ex).getCode())
                .isEqualTo(ExtMessageResultCode.MESSAGE_RECEIVER_INVALID.getCode());
    }

    @Test
    @DisplayName("真实 DailyBudgetBreaker 触发单日短信预算硬熔断抛出 118019 且未获授权 @all 抛出 118015")
    void shouldTripDailyBudgetAndGuardMentionAll() {
        SolidExtMessageProperties props = new SolidExtMessageProperties();
        MessageChannelCodec codec = createCodec(props);

        ExtMessageChannelMapper channelMapper = mock(ExtMessageChannelMapper.class);
        ExtMessageTemplateMapper templateMapper = mock(ExtMessageTemplateMapper.class);
        ExtMessageLogMapper logMapper = mock(ExtMessageLogMapper.class);

        io.github.atengk.boot.sms.template.SmsTemplate mockBaseSms = mock(io.github.atengk.boot.sms.template.SmsTemplate.class);
        InMemoryDailyBudgetBreaker breaker = new InMemoryDailyBudgetBreaker(new SmsGuardProperties(), null, FIXED_CLOCK);
        SmsChannelFoundationAdapter smsAdapter = new SmsChannelFoundationAdapter(
                providerOf(mockBaseSms), providerOf(breaker), null);
        when(mockBaseSms.sendWithChannel(any(), any())).thenReturn(
                io.github.atengk.boot.sms.model.SmsResult.success(
                        "extmsg:t100:sms_limited",
                        io.github.atengk.boot.sms.model.SmsSupplier.ALIYUN,
                        "biz-1",
                        "req-1",
                        1
                ));

        ExtMessageTemplate smsTpl = buildTemplate(1L, 100L, "quota_sms", "SMS", "TEXT", 0, 0);
        ExtMessageChannel smsChannel = buildSmsChannel(11L, 100L, "sms_limited", 1, 0, codec, 1L);

        when(templateMapper.selectOne(any())).thenReturn(smsTpl);
        when(channelMapper.selectOne(any())).thenReturn(smsChannel);
        when(logMapper.insert(any(ExtMessageLog.class))).thenReturn(1);

        ExtMessageSendService sendService = createSendService(
                props, codec, channelMapper, templateMapper, logMapper,
                null, null, null, smsAdapter, null, null);

        // 第 1 条通过，第 2 条立即熔断 118019
        MessageSendResult first = sendService.send(new MessageSendCommand(
                100L, "quota_sms", null, List.of("13800138000"), List.of(), Map.of(), null, null, List.of(), List.of(), false));
        assertThat(first.status()).isEqualTo(MessageSendStatus.SUCCESS);

        assertThatThrownBy(() -> sendService.send(new MessageSendCommand(
                100L, "quota_sms", null, List.of("13800138001"), List.of(), Map.of(), null, null, List.of(), List.of(), false)))
                .isInstanceOf(BusinessException.class)
                .extracting(ex -> ((BusinessException) ex).getCode())
                .isEqualTo(ExtMessageResultCode.MESSAGE_DAILY_QUOTA_EXCEEDED.getCode());

        // 未授权 @all 抛出 118015
        ExtMessageTemplate robotTpl = buildTemplate(2L, 100L, "wecom_no_all", "WECOM", "TEXT", 0, 0);
        ExtMessageChannel robotChannel = buildRobotChannel(12L, 100L, "wecom_100", codec);
        when(templateMapper.selectOne(any())).thenReturn(robotTpl);
        when(channelMapper.selectOne(any())).thenReturn(robotChannel);

        assertThatThrownBy(() -> sendService.send(new MessageSendCommand(
                100L, "wecom_no_all", null, List.of(), List.of(), Map.of(), null, null, List.of(), List.of(), true)))
                .isInstanceOf(BusinessException.class)
                .extracting(ex -> ((BusinessException) ex).getCode())
                .isEqualTo(ExtMessageResultCode.MESSAGE_MENTION_ALL_FORBIDDEN.getCode());
    }

    @Test
    @DisplayName("sendAsync 透传 Tenant/User/MDC 上下文，且 sendAfterCommit 回滚绝不发送、提交后异步发送")
    void shouldPropagateContextOnAsyncAndGuardTransactionRollback() throws Exception {
        SolidExtMessageProperties props = new SolidExtMessageProperties();
        MessageChannelCodec codec = createCodec(props);

        ExtMessageChannelMapper channelMapper = mock(ExtMessageChannelMapper.class);
        ExtMessageTemplateMapper templateMapper = mock(ExtMessageTemplateMapper.class);
        ExtMessageLogMapper logMapper = mock(ExtMessageLogMapper.class);
        MailChannelClient mailClient = mock(MailChannelClient.class);

        ExtMessageTemplate mailTpl = buildTemplate(1L, 100L, "mail_notice", "EMAIL", "TEXT", 0, 0);
        mailTpl.setTitleTemplate("通知");
        ExtMessageChannel mailChannel = buildMailChannel(15L, 100L, "mail_100", codec);

        when(templateMapper.selectOne(any())).thenReturn(mailTpl);
        when(channelMapper.selectOne(any())).thenReturn(mailChannel);
        when(mailClient.sendMail(any(), any(), any(), any(), any(), any(), any(Boolean.class)))
                .thenReturn(new SmsChannelClient.ChannelDeliveryOutcome(true, "msg-async-1", null, null));

        List<ExtMessageLog> insertedLogs = new ArrayList<>();
        when(logMapper.insert(any(ExtMessageLog.class))).thenAnswer(inv -> {
            ExtMessageLog log = inv.getArgument(0);
            insertedLogs.add(log);
            return 1;
        });

        ExtMessageSendService sendService = createSendService(
                props, codec, channelMapper, templateMapper, logMapper,
                null, null, null, null, mailClient, null);

        // 1. sendAsync 四维上下文快照透传
        TenantContextHolder.setTenantId(100L);
        UserContextHolder.set("asyncUser");
        MDC.put("traceId", "trace-8d-async");
        MessageSendResult asyncRes = sendService.sendAsync(new MessageSendCommand(
                null, "mail_notice", null, List.of("a@example.com"), List.of(), Map.of(), null, null, List.of(), List.of(), false
        )).get(5, TimeUnit.SECONDS);

        assertThat(asyncRes.status()).isEqualTo(MessageSendStatus.SUCCESS);
        assertThat(insertedLogs).hasSize(1);
        assertThat(insertedLogs.get(0).getTenantId()).isEqualTo(100L);
        assertThat(insertedLogs.get(0).getTraceId()).isEqualTo("trace-8d-async");
        assertThat(insertedLogs.get(0).getCreateBy()).isEqualTo("asyncUser");

        // 2. 事务回滚绝不触发 sendAfterCommit；提交后异步投递
        AtomicInteger callCounter = new AtomicInteger();
        when(mailClient.sendMail(any(), any(), any(), any(), any(), any(), any(Boolean.class))).thenAnswer(inv -> {
            callCounter.incrementAndGet();
            return new SmsChannelClient.ChannelDeliveryOutcome(true, "tx-ok", null, null);
        });

        PlatformTransactionManager txManager = new StubSyncTransactionManager();
        TransactionTemplate txTemplate = new TransactionTemplate(txManager);

        txTemplate.executeWithoutResult(status -> {
            sendService.sendAfterCommit(new MessageSendCommand(
                    100L, "mail_notice", null, List.of("rollback@example.com"), List.of(), Map.of(), null, null, List.of(), List.of(), false));
            status.setRollbackOnly();
        });
        Thread.sleep(100L);
        assertThat(callCounter.get()).isZero();

        txTemplate.executeWithoutResult(status -> sendService.sendAfterCommit(new MessageSendCommand(
                100L, "mail_notice", null, List.of("commit@example.com"), List.of(), Map.of(), null, null, List.of(), List.of(), false)));
        long deadline = System.currentTimeMillis() + 3000L;
        while (callCounter.get() == 0 && System.currentTimeMillis() < deadline) {
            Thread.sleep(20L);
        }
        assertThat(callCounter.get()).isEqualTo(1);
    }

    @Test
    @DisplayName("根行 CAS 不可变重发：3 次上限管控、成功后置 retryResolved=1 且 VO 零密文、停用渠道拒绝重发")
    void shouldEnforceRootCasResendAndHideEncryptedColumnsFromVo() {
        SolidExtMessageProperties props = new SolidExtMessageProperties();
        props.setMaxResendAttempts(3);
        MessageChannelCodec codec = createCodec(props);

        ExtMessageChannelMapper channelMapper = mock(ExtMessageChannelMapper.class);
        ExtMessageLogMapper logMapper = mock(ExtMessageLogMapper.class);
        MailChannelClient mailClient = mock(MailChannelClient.class);

        MessageWebhookSecurityGuard guard = new MessageWebhookSecurityGuard(
                props, new MockEnvironment(),
                host -> new InetAddress[]{InetAddress.getByAddress(host, new byte[]{1, 2, 3, 4})}
        );
        MessageDeliveryExecutor executor = new MessageDeliveryExecutor(
                channelMapper, logMapper, codec, guard, props,
                emptyProvider(), emptyProvider(), emptyProvider(), providerOf(mailClient)
        );
        MessageLogService logService = new MessageLogService(
                logMapper, codec, guard, executor, props, emptyProvider(), FIXED_CLOCK
        );

        ExtMessageChannel mailChannel = buildMailChannel(15L, 100L, "mail_100", codec);
        Map<Long, ExtMessageLog> store = new ConcurrentHashMap<>();
        ExtMessageLog rootFailed = new ExtMessageLog();
        rootFailed.setId(5000L);
        rootFailed.setTenantId(100L);
        rootFailed.setRootLogId(5000L);
        rootFailed.setChannelId(15L);
        rootFailed.setChannelCode("mail_100");
        rootFailed.setChannelTenantId(100L);
        rootFailed.setChannelType("EMAIL");
        rootFailed.setTemplateId(1L);
        rootFailed.setTemplateCode("mail_tpl");
        rootFailed.setReceiverType("EMAIL");
        rootFailed.setReceiverMasked("u***@example.com");
        rootFailed.setReceiverEncrypted("user@example.com");
        rootFailed.setRenderedSubject("系统告警");
        rootFailed.setRenderedSnippet("告警正文");
        rootFailed.setResendPayloadJson("{\"channelType\":\"EMAIL\",\"channelId\":15,\"channelCode\":\"mail_100\","
                + "\"channelTenantId\":100,\"templateId\":1,\"templateTenantId\":100,\"templateCode\":\"mail_tpl\","
                + "\"contentType\":\"TEXT\",\"renderedSubject\":\"系统告警\",\"renderedContent\":\"告警正文\"}");
        rootFailed.setStatus("FAILED");
        rootFailed.setIsTest(0);
        rootFailed.setRetryable(1);
        rootFailed.setRetryCount(0);
        rootFailed.setRetryResolved(0);
        store.put(5000L, rootFailed);

        when(logMapper.selectOne(any())).thenAnswer(inv -> store.get(5000L));
        when(channelMapper.selectOne(any())).thenReturn(mailChannel);
        when(logMapper.insert(any(ExtMessageLog.class))).thenAnswer(inv -> {
            ExtMessageLog row = inv.getArgument(0);
            store.put(row.getId(), row);
            return 1;
        });

        // 模拟根行原子 CAS：未闭环且 retryCount < 3 允许递增，闭环时同时置 retryResolved=1 并清空暂存密文
        AtomicInteger casAttempt = new AtomicInteger(0);
        when(logMapper.update(any(), any())).thenAnswer(inv -> {
            int attempt = casAttempt.incrementAndGet();
            if (attempt == 1) {
                rootFailed.setRetryCount(1);
                return 1;
            }
            if (attempt == 2) {
                LambdaUpdateWrapper<?> wrapper = inv.getArgument(1);
                assertThat(wrapper.getSqlSet())
                        .contains("retry_resolved")
                        .contains("receiver_encrypted")
                        .contains("resend_payload_json");
                rootFailed.setRetryResolved(1);
                rootFailed.setReceiverEncrypted(null);
                rootFailed.setResendPayloadJson(null);
                return 1;
            }
            return 0;
        });

        when(mailClient.sendMail(any(), any(), any(), any(), any(), any(), any(Boolean.class)))
                .thenReturn(new SmsChannelClient.ChannelDeliveryOutcome(true, "resend-msg-ok", null, null));

        TenantContextHolder.setTenantId(100L);
        MessageLogDetailVO childVo = logService.resendLog(5000L);
        assertThat(childVo.getRootLogId()).isEqualTo(5000L);
        assertThat(childVo.getRetryFromLogId()).isEqualTo(5000L);
        assertThat(childVo.getStatus()).isEqualTo("SUCCESS");
        assertThat(childVo.getRetryResolved()).isEqualTo(1);
        assertThat(childVo.getCanResend()).isFalse();
        assertThat(rootFailed.getStatus()).isEqualTo("FAILED");
        assertThat(rootFailed.getReceiverEncrypted()).isNull();
        assertThat(rootFailed.getResendPayloadJson()).isNull();

        MessageLogDetailVO rootVo = logService.getLogDetail(5000L);
        assertThat(rootVo.getCanResend()).isFalse();

        // 已闭环再次重发 CAS 返回 0 行 -> 抛出 118021
        assertThatThrownBy(() -> logService.resendLog(5000L))
                .isInstanceOf(BusinessException.class)
                .extracting(ex -> ((BusinessException) ex).getCode())
                .isEqualTo(ExtMessageResultCode.MESSAGE_LOG_RESEND_NOT_ALLOWED.getCode());

        // 未闭环台账若对应渠道已停用 -> 拒绝重发并返回 118003
        rootFailed.setRetryResolved(0);
        rootFailed.setReceiverEncrypted("user@example.com");
        rootFailed.setResendPayloadJson("{\"channelType\":\"EMAIL\",\"channelId\":15,\"channelCode\":\"mail_100\","
                + "\"channelTenantId\":100,\"templateId\":1,\"templateTenantId\":100,\"templateCode\":\"mail_tpl\","
                + "\"contentType\":\"TEXT\",\"renderedSubject\":\"系统告警\",\"renderedContent\":\"告警正文\"}");
        mailChannel.setStatus(1);
        assertThatThrownBy(() -> logService.resendLog(5000L))
                .isInstanceOf(BusinessException.class)
                .extracting(ex -> ((BusinessException) ex).getCode())
                .isEqualTo(ExtMessageResultCode.MESSAGE_CHANNEL_DISABLED.getCode());
    }

    private static ExtMessageSendService createSendService(
            SolidExtMessageProperties props,
            MessageChannelCodec codec,
            ExtMessageChannelMapper channelMapper,
            ExtMessageTemplateMapper templateMapper,
            ExtMessageLogMapper logMapper,
            RemoteTenantService remoteTenantService,
            RemoteRecipientService remoteRecipientService,
            RemoteUserService remoteUserService,
            SmsChannelClient smsClient,
            MailChannelClient mailClient,
            NotificationOperations notificationOps
    ) {
        MessageWebhookSecurityGuard guard = new MessageWebhookSecurityGuard(
                props, new MockEnvironment(),
                host -> new InetAddress[]{InetAddress.getByAddress(host, new byte[]{1, 2, 3, 4})}
        );
        MessageDeliveryExecutor executor = new MessageDeliveryExecutor(
                channelMapper, logMapper, codec, guard, props,
                providerOf(remoteTenantService),
                providerOf(notificationOps),
                providerOf(smsClient),
                providerOf(mailClient)
        );
        return new ExtMessageSendService(
                channelMapper,
                templateMapper,
                codec,
                new MessageTemplateRenderEngine(),
                guard,
                executor,
                props,
                emptyProvider(),
                providerOf(remoteRecipientService),
                providerOf(remoteUserService),
                FIXED_CLOCK
        );
    }

    private static MessageChannelCodec createCodec(SolidExtMessageProperties props) {
        MessageWebhookSecurityGuard guard = new MessageWebhookSecurityGuard(
                props, new MockEnvironment(),
                host -> new InetAddress[]{InetAddress.getByAddress(host, new byte[]{1, 2, 3, 4})}
        );
        return new MessageChannelCodec(guard);
    }

    private static ExtMessageTemplate buildTemplate(
            long id,
            long tenantId,
            String code,
            String channelType,
            String contentType,
            int platformShared,
            int allowMentionAll
    ) {
        ExtMessageTemplate tpl = new ExtMessageTemplate();
        tpl.setId(id);
        tpl.setTenantId(tenantId);
        tpl.setTemplateName(code);
        tpl.setTemplateCode(code);
        tpl.setChannelType(channelType);
        tpl.setContentType(contentType);
        tpl.setContentTemplate("您好，系统提醒");
        tpl.setAllowMentionAll(allowMentionAll);
        tpl.setPlatformShared(platformShared);
        tpl.setStatus(0);
        return tpl;
    }

    private static ExtMessageChannel buildSmsChannel(
            long id,
            long tenantId,
            String code,
            int isDefault,
            int platformShared,
            MessageChannelCodec codec,
            long dailyQuota
    ) {
        ExtMessageChannel ch = new ExtMessageChannel();
        ch.setId(id);
        ch.setTenantId(tenantId);
        ch.setChannelName(code);
        ch.setChannelCode(code);
        ch.setChannelType("SMS");
        ch.setProviderCode("aliyun");
        ch.setPublicConfigJson(codec.serializePublicConfig(MessageChannelPublicConfig.builder()
                .supplier("ALIYUN")
                .accessKeyId("ak-" + tenantId)
                .signName("云企签")
                .defaultTemplateId("SMS_1001")
                .dailyQuota(dailyQuota)
                .build()));
        ch.setSecretConfigJson(codec.serializeSecretConfig(MessageChannelSecretConfig.builder()
                .accessKeySecret("secret-" + tenantId)
                .build()));
        ch.setIsDefault(isDefault);
        ch.setPlatformShared(platformShared);
        ch.setStatus(0);
        return ch;
    }

    private static ExtMessageChannel buildMailChannel(long id, long tenantId, String code, MessageChannelCodec codec) {
        ExtMessageChannel ch = new ExtMessageChannel();
        ch.setId(id);
        ch.setTenantId(tenantId);
        ch.setChannelName(code);
        ch.setChannelCode(code);
        ch.setChannelType("EMAIL");
        ch.setProviderCode("smtp");
        ch.setPublicConfigJson(codec.serializePublicConfig(MessageChannelPublicConfig.builder()
                .host("smtp.example.com")
                .port(465)
                .username("bot@example.com")
                .authMode("PASSWORD")
                .build()));
        ch.setSecretConfigJson(codec.serializeSecretConfig(MessageChannelSecretConfig.builder()
                .password("pwd-" + tenantId)
                .build()));
        ch.setIsDefault(1);
        ch.setPlatformShared(0);
        ch.setStatus(0);
        return ch;
    }

    private static ExtMessageChannel buildRobotChannel(long id, long tenantId, String code, MessageChannelCodec codec) {
        ExtMessageChannel ch = new ExtMessageChannel();
        ch.setId(id);
        ch.setTenantId(tenantId);
        ch.setChannelName(code);
        ch.setChannelCode(code);
        ch.setChannelType("WECOM");
        ch.setProviderCode("wecom");
        ch.setPublicConfigJson(codec.serializePublicConfig(MessageChannelPublicConfig.builder().permitsPerMinute(20).build()));
        ch.setSecretConfigJson(codec.serializeSecretConfig(MessageChannelSecretConfig.builder()
                .webhookUrl("https://qyapi.weixin.qq.com/cgi-bin/webhook/send?key=k1")
                .build()));
        ch.setIsDefault(1);
        ch.setPlatformShared(0);
        ch.setStatus(0);
        return ch;
    }

    @SuppressWarnings("unchecked")
    private static <T> ObjectProvider<T> emptyProvider() {
        return mock(ObjectProvider.class);
    }

    @SuppressWarnings("unchecked")
    private static <T> ObjectProvider<T> providerOf(T instance) {
        if (instance == null) {
            return emptyProvider();
        }
        ObjectProvider<T> provider = mock(ObjectProvider.class);
        when(provider.getIfAvailable()).thenReturn(instance);
        return provider;
    }

    private static final class StubSyncTransactionManager extends AbstractPlatformTransactionManager {

        @Override
        protected Object doGetTransaction() {
            return new Object();
        }

        @Override
        protected void doBegin(Object transaction, TransactionDefinition definition) {
            // 测试占位事务开启
        }

        @Override
        protected void doCommit(DefaultTransactionStatus status) {
            // 测试占位事务提交
        }

        @Override
        protected void doRollback(DefaultTransactionStatus status) {
            // 测试占位事务回滚
        }
    }
}
