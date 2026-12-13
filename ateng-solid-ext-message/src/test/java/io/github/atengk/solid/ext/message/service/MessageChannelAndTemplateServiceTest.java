package io.github.atengk.solid.ext.message.service;

import com.baomidou.mybatisplus.core.MybatisConfiguration;
import com.baomidou.mybatisplus.core.metadata.TableInfoHelper;
import com.sun.net.httpserver.HttpServer;
import io.github.atengk.boot.core.exception.BusinessException;
import io.github.atengk.boot.notification.template.NotificationOperations;
import io.github.atengk.solid.ext.message.entity.ExtMessageChannel;
import io.github.atengk.solid.ext.message.entity.ExtMessageLog;
import io.github.atengk.solid.ext.message.entity.ExtMessageTemplate;
import io.github.atengk.solid.ext.message.enums.ExtMessageResultCode;
import io.github.atengk.solid.ext.message.mapper.ExtMessageChannelMapper;
import io.github.atengk.solid.ext.message.mapper.ExtMessageLogMapper;
import io.github.atengk.solid.ext.message.mapper.ExtMessageTemplateMapper;
import io.github.atengk.solid.ext.message.model.MessageChannelPublicConfig;
import io.github.atengk.solid.ext.message.model.MessageChannelSecretConfig;
import io.github.atengk.solid.ext.message.model.MessageTemplateVariableSchema;
import io.github.atengk.solid.ext.message.properties.SolidExtMessageProperties;
import io.github.atengk.solid.ext.message.request.MessageChannelCreateRequest;
import io.github.atengk.solid.ext.message.request.MessageChannelTestRequest;
import io.github.atengk.solid.ext.message.request.MessageChannelUpdateRequest;
import io.github.atengk.solid.ext.message.request.MessageTemplateCreateRequest;
import io.github.atengk.solid.ext.message.support.MessageChannelCodec;
import io.github.atengk.solid.ext.message.support.MessageChannelEvictPublisher;
import io.github.atengk.solid.ext.message.support.MessageTemplateRenderEngine;
import io.github.atengk.solid.ext.message.support.MessageWebhookSecurityGuard;
import io.github.atengk.solid.ext.message.vo.MessageChannelDetailVO;
import io.github.atengk.solid.ext.message.vo.MessageChannelTestResultVO;
import org.apache.ibatis.builder.MapperBuilderAssistant;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.mock.env.MockEnvironment;

import java.io.OutputStream;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.concurrent.atomic.AtomicReference;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * {@link MessageChannelService} 与 {@link MessageTemplateService} 核心业务规则与凭据合并/安全守卫单元测试。
 *
 * @author Ateng
 * @since 2026-12-13
 */
class MessageChannelAndTemplateServiceTest {

    private static final Clock FIXED_CLOCK = Clock.fixed(Instant.parse("2026-12-13T08:00:00Z"), ZoneOffset.UTC);

    @BeforeAll
    static void initTableInfo() {
        MapperBuilderAssistant assistant = new MapperBuilderAssistant(new MybatisConfiguration(), "");
        TableInfoHelper.initTableInfo(assistant, ExtMessageChannel.class);
        TableInfoHelper.initTableInfo(assistant, ExtMessageTemplate.class);
        TableInfoHelper.initTableInfo(assistant, ExtMessageLog.class);
    }

    @Test
    @DisplayName("编辑渠道凭据留空保持既有密文、显式 clear 置空，且 VO 绝对零明文凭据")
    @SuppressWarnings("unchecked")
    void shouldPreserveSecretsWhenBlankClearOnFlagAndNeverLeakInVo() {
        ExtMessageChannelMapper channelMapper = mock(ExtMessageChannelMapper.class);
        ExtMessageTemplateMapper templateMapper = mock(ExtMessageTemplateMapper.class);
        ExtMessageLogMapper logMapper = mock(ExtMessageLogMapper.class);
        NotificationOperations notificationOps = mock(NotificationOperations.class);

        SolidExtMessageProperties props = new SolidExtMessageProperties();
        MockEnvironment env = new MockEnvironment();
        MessageWebhookSecurityGuard guard = new MessageWebhookSecurityGuard(
                props,
                env,
                host -> new InetAddress[]{InetAddress.getByAddress(host, new byte[]{1, 2, 3, 4})}
        );
        MessageChannelCodec codec = new MessageChannelCodec(guard);
        MessageChannelEvictPublisher evictPublisher = new MessageChannelEvictPublisher(
                providerOf(notificationOps),
                emptyProvider(),
                emptyProvider()
        );
        MessageChannelService service = new MessageChannelService(
                channelMapper,
                templateMapper,
                logMapper,
                codec,
                evictPublisher,
                props,
                emptyProvider(),
                providerOf(notificationOps),
                emptyProvider(),
                emptyProvider(),
                FIXED_CLOCK
        );

        ExtMessageChannel existing = new ExtMessageChannel();
        existing.setId(101L);
        existing.setTenantId(0L);
        existing.setChannelName("告警钉钉群");
        existing.setChannelCode("dingtalk_ops");
        existing.setChannelType("DINGTALK");
        existing.setProviderCode("dingtalk");
        existing.setPublicConfigJson(codec.serializePublicConfig(MessageChannelPublicConfig.builder().permitsPerMinute(20).build()));
        existing.setSecretConfigJson(codec.serializeSecretConfig(MessageChannelSecretConfig.builder()
                .webhookUrl("https://oapi.dingtalk.com/robot/send?access_token=secret-token-xyz")
                .webhookSecret("SEC-original-secret")
                .build()));
        existing.setIsDefault(1);
        existing.setPlatformShared(0);
        existing.setStatus(0);
        existing.setVersion(1);

        when(channelMapper.selectOne(any())).thenReturn(existing);
        when(channelMapper.updateById(any(ExtMessageChannel.class))).thenReturn(1);

        // 1. 留空更新：两个敏感字段都不改
        MessageChannelUpdateRequest keepReq = new MessageChannelUpdateRequest();
        keepReq.setChannelName("告警钉钉群-改");
        keepReq.setPublicConfig(MessageChannelPublicConfig.builder().permitsPerMinute(15).build());
        keepReq.setIsDefault(1);

        MessageChannelDetailVO vo1 = service.updateChannel(101L, keepReq);
        assertThat(vo1.getSecretStatus().isWebhookUrlConfigured()).isTrue();
        assertThat(vo1.getSecretStatus().getWebhookUrlMasked()).isEqualTo("https://oapi.dingtalk.com/***");
        assertThat(vo1.getSecretStatus().isWebhookSecretConfigured()).isTrue();
        assertThat(vo1.toString()).doesNotContain("secret-token-xyz").doesNotContain("SEC-original-secret");
        verify(notificationOps).evictChannelCache("extmsg:t0:dingtalk_ops");

        // 2. 显式 clearWebhookSecret=true 清除可选加签密钥
        MessageChannelUpdateRequest clearReq = new MessageChannelUpdateRequest();
        clearReq.setChannelName("告警钉钉群-去签");
        clearReq.setPublicConfig(MessageChannelPublicConfig.builder().permitsPerMinute(15).build());
        clearReq.setClearWebhookSecret(true);

        MessageChannelDetailVO vo2 = service.updateChannel(101L, clearReq);
        assertThat(vo2.getSecretStatus().isWebhookSecretConfigured()).isFalse();
        assertThat(vo2.getSecretStatus().isWebhookUrlConfigured()).isTrue();
    }

    @Test
    @DisplayName("非平台/群机器人禁止开启 platformShared 且被模板绑定时删除抛出 118005")
    @SuppressWarnings("unchecked")
    void shouldBlockShareForRobotAndBlockDeleteWhenChannelInUse() {
        ExtMessageChannelMapper channelMapper = mock(ExtMessageChannelMapper.class);
        ExtMessageTemplateMapper templateMapper = mock(ExtMessageTemplateMapper.class);
        ExtMessageLogMapper logMapper = mock(ExtMessageLogMapper.class);

        SolidExtMessageProperties props = new SolidExtMessageProperties();
        MockEnvironment env = new MockEnvironment();
        MessageWebhookSecurityGuard guard = new MessageWebhookSecurityGuard(
                props, env, host -> new InetAddress[]{InetAddress.getByAddress(host, new byte[]{1, 2, 3, 4})});
        MessageChannelCodec codec = new MessageChannelCodec(guard);
        MessageChannelService channelService = new MessageChannelService(
                channelMapper, templateMapper, logMapper, codec,
                new MessageChannelEvictPublisher(emptyProvider(), emptyProvider(), emptyProvider()),
                props, emptyProvider(), emptyProvider(), emptyProvider(), emptyProvider(), FIXED_CLOCK
        );

        MessageChannelCreateRequest robotShareReq = new MessageChannelCreateRequest();
        robotShareReq.setChannelName("共享企微禁止");
        robotShareReq.setChannelCode("wecom_bad_share");
        robotShareReq.setChannelType("WECOM");
        robotShareReq.setPlatformShared(1);
        robotShareReq.setPublicConfig(new MessageChannelPublicConfig());
        robotShareReq.setSecretConfig(MessageChannelSecretConfig.builder()
                .webhookUrl("https://qyapi.weixin.qq.com/cgi-bin/webhook/send?key=mock")
                .build());

        assertThatThrownBy(() -> channelService.createChannel(robotShareReq))
                .isInstanceOf(BusinessException.class)
                .extracting("code")
                .isEqualTo(ExtMessageResultCode.MESSAGE_CHANNEL_SHARE_FORBIDDEN.getCode());

        ExtMessageChannel owned = new ExtMessageChannel();
        owned.setId(202L);
        owned.setTenantId(0L);
        owned.setChannelCode("wecom_ops");
        owned.setChannelType("WECOM");
        when(channelMapper.selectOne(any())).thenReturn(owned);
        when(templateMapper.selectCount(any())).thenReturn(2L);

        assertThatThrownBy(() -> channelService.deleteChannel(202L))
                .isInstanceOf(BusinessException.class)
                .extracting("code")
                .isEqualTo(ExtMessageResultCode.MESSAGE_CHANNEL_IN_USE.getCode());
    }

    @Test
    @DisplayName("非生产本地 Mock HttpServer 群机器人试发应当记录 is_test=1 与 retryable=0 台账")
    void shouldExecuteRobotChannelTestAgainstLocalHttpServerAndRecordAuditLog() throws Exception {
        AtomicReference<String> receivedBody = new AtomicReference<>();
        HttpServer server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/robot", exchange -> {
            byte[] reqBytes = exchange.getRequestBody().readAllBytes();
            receivedBody.set(new String(reqBytes, StandardCharsets.UTF_8));
            byte[] resp = "{\"errcode\":0,\"errmsg\":\"ok\"}".getBytes(StandardCharsets.UTF_8);
            exchange.getResponseHeaders().set("Content-Type", "application/json");
            exchange.sendResponseHeaders(200, resp.length);
            try (OutputStream out = exchange.getResponseBody()) {
                out.write(resp);
            }
        });
        server.start();
        try {
            ExtMessageChannelMapper channelMapper = mock(ExtMessageChannelMapper.class);
            ExtMessageTemplateMapper templateMapper = mock(ExtMessageTemplateMapper.class);
            ExtMessageLogMapper logMapper = mock(ExtMessageLogMapper.class);

            io.github.atengk.boot.notification.properties.NotificationProperties np =
                    new io.github.atengk.boot.notification.properties.NotificationProperties();
            io.github.atengk.boot.notification.template.NotificationTemplate notificationTemplate =
                    new io.github.atengk.boot.notification.template.NotificationTemplate(
                            np,
                            new io.github.atengk.boot.notification.channel.NotificationChannelRegistry(
                                    np.getDefaultChannel(), np.getRegistry()),
                            List.of(new io.github.atengk.boot.notification.provider.WeComNotificationProvider()),
                            new io.github.atengk.boot.notification.limiter.InMemoryNotificationRateLimiter(np.getRateLimit()),
                            org.springframework.web.client.RestClient.builder().build()
                    );

            SolidExtMessageProperties props = new SolidExtMessageProperties();
            props.setAllowPrivateWebhookInNonProd(true);
            MockEnvironment devEnv = new MockEnvironment();
            devEnv.setActiveProfiles("dev");

            MessageChannelCodec codec = new MessageChannelCodec(new MessageWebhookSecurityGuard(props, devEnv));
            MessageChannelService service = new MessageChannelService(
                    channelMapper, templateMapper, logMapper, codec,
                    new MessageChannelEvictPublisher(emptyProvider(), emptyProvider(), emptyProvider()),
                    props, emptyProvider(), providerOf(notificationTemplate), emptyProvider(), emptyProvider(), FIXED_CLOCK
            );

            MessageChannelTestRequest req = new MessageChannelTestRequest();
            req.setChannelType("WECOM");
            req.setPublicConfig(new MessageChannelPublicConfig());
            req.setSecretConfig(MessageChannelSecretConfig.builder()
                    .webhookUrl("http://127.0.0.1:" + server.getAddress().getPort() + "/robot")
                    .build());
            req.setTestContent("本地连通性测试消息");

            MessageChannelTestResultVO res = service.testChannel(req);
            assertThat(res.isSuccess()).isTrue();
            assertThat(receivedBody.get()).contains("本地连通性测试消息");

            ArgumentCaptor<ExtMessageLog> logCaptor = ArgumentCaptor.forClass(ExtMessageLog.class);
            verify(logMapper).insert(logCaptor.capture());
            ExtMessageLog inserted = logCaptor.getValue();
            assertThat(inserted.getIsTest()).isEqualTo(1);
            assertThat(inserted.getRetryable()).isEqualTo(0);
            assertThat(inserted.getReceiverEncrypted()).isNull();
            assertThat(inserted.getResendPayloadJson()).isNull();
        } finally {
            server.stop(0);
        }
    }

    @Test
    @DisplayName("新建模板若绑定异通道渠道应当抛出 118012 校验阻断")
    void shouldRejectTemplateWhenBoundChannelTypeMismatches() {
        ExtMessageTemplateMapper templateMapper = mock(ExtMessageTemplateMapper.class);
        ExtMessageChannelMapper channelMapper = mock(ExtMessageChannelMapper.class);
        MessageTemplateService templateService = new MessageTemplateService(
                templateMapper, channelMapper, new MessageTemplateRenderEngine(), emptyProvider()
        );

        ExtMessageChannel emailChannel = new ExtMessageChannel();
        emailChannel.setId(301L);
        emailChannel.setTenantId(0L);
        emailChannel.setChannelType("EMAIL");
        when(templateMapper.selectCount(any())).thenReturn(0L);
        when(channelMapper.selectOne(any())).thenReturn(emailChannel);

        MessageTemplateCreateRequest req = new MessageTemplateCreateRequest();
        req.setTemplateName("企微绑定邮件错误模板");
        req.setTemplateCode("bad_bind_tpl");
        req.setChannelType("WECOM");
        req.setChannelId(301L);
        req.setContentType("TEXT");
        req.setContentTemplate("通知 ${msg}");
        req.setVariableSchema(List.of(MessageTemplateVariableSchema.builder().key("msg").build()));

        assertThatThrownBy(() -> templateService.createTemplate(req))
                .isInstanceOf(BusinessException.class)
                .extracting("code")
                .isEqualTo(ExtMessageResultCode.MESSAGE_TEMPLATE_CONTENT_TYPE_INVALID.getCode());
    }

    @SuppressWarnings("unchecked")
    private static <T> ObjectProvider<T> providerOf(T instance) {
        ObjectProvider<T> provider = mock(ObjectProvider.class);
        when(provider.getIfAvailable()).thenReturn(instance);
        return provider;
    }

    @SuppressWarnings("unchecked")
    private static <T> ObjectProvider<T> emptyProvider() {
        return mock(ObjectProvider.class);
    }
}
