package io.github.atengk.solid.ext.message.provider;

import io.github.atengk.boot.core.exception.BusinessException;
import io.github.atengk.boot.mail.model.MailAccount;
import io.github.atengk.boot.notification.channel.NotificationChannel;
import io.github.atengk.boot.sms.model.SmsChannel;
import io.github.atengk.boot.sms.model.SmsSupplier;
import io.github.atengk.solid.ext.message.entity.ExtMessageChannel;
import io.github.atengk.solid.ext.message.enums.ExtMessageResultCode;
import io.github.atengk.solid.ext.message.mapper.ExtMessageChannelMapper;
import io.github.atengk.solid.ext.message.model.MessageChannelPublicConfig;
import io.github.atengk.solid.ext.message.model.MessageChannelSecretConfig;
import io.github.atengk.solid.ext.message.properties.SolidExtMessageProperties;
import io.github.atengk.solid.ext.message.support.MessageChannelCodec;
import io.github.atengk.solid.ext.message.support.MessageWebhookSecurityGuard;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.NullAndEmptySource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.mock.env.MockEnvironment;

import java.net.InetAddress;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

/**
 * {@link DynamicSmsChannelProvider}、{@link DynamicMailAccountProvider} 与
 * {@link DynamicNotificationChannelProvider} 命名空间严格隔离单元测试。
 *
 * @author Ateng
 * @since 2026-12-13
 */
class ExtMessageDynamicProvidersTest {

    @ParameterizedTest
    @NullAndEmptySource
    @ValueSource(strings = {
            "default",
            "otp_sms",
            "aliyun",
            "extauth:t100:otp",
            "extmsg:100:bad",
            "extmsg:t-1:bad",
            "extmsg:t100:UPPER_CASE"
    })
    @DisplayName("非 extmsg:t{tenantId}:{channelCode} 名称一律零查库返回 null，绝不回落或干扰静态 YAML")
    void shouldReturnNullImmediatelyWithoutDbQueryForNonExtMsgNames(String foreignName) {
        ExtMessageChannelMapper channelMapper = mock(ExtMessageChannelMapper.class);
        MessageWebhookSecurityGuard guard = createGuard(true);
        MessageChannelCodec codec = new MessageChannelCodec(guard);

        DynamicSmsChannelProvider smsProvider = new DynamicSmsChannelProvider(channelMapper, codec);
        DynamicMailAccountProvider mailProvider = new DynamicMailAccountProvider(channelMapper, codec);
        DynamicNotificationChannelProvider robotProvider = new DynamicNotificationChannelProvider(
                channelMapper, codec, guard);

        assertThat(smsProvider.loadChannel(foreignName)).isNull();
        assertThat(mailProvider.loadAccount(foreignName)).isNull();
        assertThat(robotProvider.loadChannel(foreignName)).isNull();
        verifyNoInteractions(channelMapper);
    }

    @Test
    @DisplayName("规范命名 extmsg:t{tenantId}:{channelCode} 正确按需加载短信、邮件及协同群机器人通道")
    void shouldLoadDynamicChannelsStrictlyWithinTenantNamespace() {
        ExtMessageChannelMapper channelMapper = mock(ExtMessageChannelMapper.class);
        MessageWebhookSecurityGuard guard = createGuard(true);
        MessageChannelCodec codec = new MessageChannelCodec(guard);

        DynamicSmsChannelProvider smsProvider = new DynamicSmsChannelProvider(channelMapper, codec);
        DynamicMailAccountProvider mailProvider = new DynamicMailAccountProvider(channelMapper, codec);
        DynamicNotificationChannelProvider robotProvider = new DynamicNotificationChannelProvider(
                channelMapper, codec, guard);

        ExtMessageChannel smsEntity = new ExtMessageChannel();
        smsEntity.setId(1L);
        smsEntity.setTenantId(100L);
        smsEntity.setChannelCode("sms_main");
        smsEntity.setChannelType("SMS");
        smsEntity.setStatus(0);
        smsEntity.setPublicConfigJson(codec.serializePublicConfig(MessageChannelPublicConfig.builder()
                .supplier("ALIYUN")
                .accessKeyId("ak-100")
                .signName("云企签")
                .dailyQuota(500L)
                .build()));
        smsEntity.setSecretConfigJson(codec.serializeSecretConfig(MessageChannelSecretConfig.builder()
                .accessKeySecret("secret-ak-100")
                .build()));

        when(channelMapper.selectOne(any())).thenReturn(smsEntity);
        SmsChannel loadedSms = smsProvider.loadChannel("extmsg:t100:sms_main");
        assertThat(loadedSms).isNotNull();
        assertThat(loadedSms.getName()).isEqualTo("extmsg:t100:sms_main");
        assertThat(loadedSms.getSupplier()).isEqualTo(SmsSupplier.ALIYUN);
        assertThat(loadedSms.getAccessKeySecret()).isEqualTo("secret-ak-100");
        assertThat(loadedSms.getMaxQuota()).isEqualTo(500L);

        ExtMessageChannel mailEntity = new ExtMessageChannel();
        mailEntity.setId(2L);
        mailEntity.setTenantId(0L);
        mailEntity.setChannelCode("smtp_shared");
        mailEntity.setChannelType("EMAIL");
        mailEntity.setStatus(0);
        mailEntity.setPublicConfigJson(codec.serializePublicConfig(MessageChannelPublicConfig.builder()
                .host("smtp.exmail.qq.com")
                .port(465)
                .username("no-reply@example.com")
                .authMode("PASSWORD")
                .build()));
        mailEntity.setSecretConfigJson(codec.serializeSecretConfig(MessageChannelSecretConfig.builder()
                .password("smtp-pass-0")
                .build()));

        when(channelMapper.selectOne(any())).thenReturn(mailEntity);
        MailAccount loadedMail = mailProvider.loadAccount("extmsg:t0:smtp_shared");
        assertThat(loadedMail).isNotNull();
        assertThat(loadedMail.getName()).isEqualTo("extmsg:t0:smtp_shared");
        assertThat(loadedMail.getHost()).isEqualTo("smtp.exmail.qq.com");
        assertThat(loadedMail.getPassword()).isEqualTo("smtp-pass-0");

        ExtMessageChannel robotEntity = new ExtMessageChannel();
        robotEntity.setId(3L);
        robotEntity.setTenantId(200L);
        robotEntity.setChannelCode("wecom_alert");
        robotEntity.setChannelType("WECOM");
        robotEntity.setStatus(0);
        robotEntity.setPublicConfigJson(codec.serializePublicConfig(MessageChannelPublicConfig.builder()
                .permitsPerMinute(20)
                .build()));
        robotEntity.setSecretConfigJson(codec.serializeSecretConfig(MessageChannelSecretConfig.builder()
                .webhookUrl("https://qyapi.weixin.qq.com/cgi-bin/webhook/send?key=ok-key")
                .build()));

        when(channelMapper.selectOne(any())).thenReturn(robotEntity);
        NotificationChannel loadedRobot = robotProvider.loadChannel("extmsg:t200:wecom_alert");
        assertThat(loadedRobot).isNotNull();
        assertThat(loadedRobot.getName()).isEqualTo("extmsg:t200:wecom_alert");
        assertThat(loadedRobot.getWebhook()).contains("qyapi.weixin.qq.com");
    }

    @Test
    @DisplayName("动态协同群机器人渠道读取到非法内网 Webhook 地址时触发 SSRF 二次复验阻断 118007")
    void shouldBlockUnsafeWebhookDuringDynamicLoad() {
        ExtMessageChannelMapper channelMapper = mock(ExtMessageChannelMapper.class);
        MessageWebhookSecurityGuard guard = createGuard(false);
        MessageChannelCodec codec = new MessageChannelCodec(guard);
        DynamicNotificationChannelProvider robotProvider = new DynamicNotificationChannelProvider(
                channelMapper, codec, guard);

        ExtMessageChannel tampered = new ExtMessageChannel();
        tampered.setId(9L);
        tampered.setTenantId(100L);
        tampered.setChannelCode("wecom_ssrf");
        tampered.setChannelType("WECOM");
        tampered.setStatus(0);
        tampered.setPublicConfigJson("{}");
        tampered.setSecretConfigJson("{\"webhookUrl\":\"https://qyapi.weixin.qq.com/cgi-bin/webhook/send?key=1\"}");

        when(channelMapper.selectOne(any())).thenReturn(tampered);

        assertThatThrownBy(() -> robotProvider.loadChannel("extmsg:t100:wecom_ssrf"))
                .isInstanceOf(BusinessException.class)
                .extracting(ex -> ((BusinessException) ex).getCode())
                .isEqualTo(ExtMessageResultCode.MESSAGE_WEBHOOK_URL_BLOCKED.getCode());
    }

    private static MessageWebhookSecurityGuard createGuard(boolean publicDns) {
        SolidExtMessageProperties props = new SolidExtMessageProperties();
        MockEnvironment env = new MockEnvironment();
        return new MessageWebhookSecurityGuard(
                props,
                env,
                host -> publicDns
                        ? new InetAddress[]{InetAddress.getByAddress(host, new byte[]{1, 2, 3, 4})}
                        : new InetAddress[]{InetAddress.getByAddress(host, new byte[]{10, 0, 0, 5})}
        );
    }
}
