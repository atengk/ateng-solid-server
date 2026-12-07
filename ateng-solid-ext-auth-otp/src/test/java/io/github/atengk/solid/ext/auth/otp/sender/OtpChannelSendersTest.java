package io.github.atengk.solid.ext.auth.otp.sender;

import io.github.atengk.boot.core.exception.BusinessException;
import io.github.atengk.boot.mail.model.MailSendResult;
import io.github.atengk.boot.mail.template.MailTemplate;
import io.github.atengk.boot.sms.model.SmsDeliveryStatus;
import io.github.atengk.boot.sms.model.SmsRequest;
import io.github.atengk.boot.sms.model.SmsResult;
import io.github.atengk.boot.sms.model.SmsSupplier;
import io.github.atengk.boot.sms.properties.SmsProperties;
import io.github.atengk.boot.sms.template.SmsTemplate;
import io.github.atengk.solid.ext.auth.otp.enums.ExtAuthOtpResultCode;
import io.github.atengk.solid.ext.auth.otp.properties.SolidExtAuthOtpProperties;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.mock.env.MockEnvironment;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * {@link SmsOtpChannelSender} 与 {@link EmailOtpChannelSender} 弱注入发信、HTML 转义与故障收敛单元测试。
 *
 * @author Ateng
 * @since 2026-12-07
 */
class OtpChannelSendersTest {

    @Test
    @DisplayName("SmsOtpChannelSender 应当构造含模板参数的 SmsRequest 并跳过底座通知频控，缺失/失败统一抛 112007")
    @SuppressWarnings("unchecked")
    void shouldSendSmsWithTemplateParamsAndWrapFailureAs112007() {
        SolidExtAuthOtpProperties props = new SolidExtAuthOtpProperties();
        props.getSms().setChannel("aliyun");
        props.getSms().setTemplateId("SMS_LOGIN_001");
        props.getSms().setCodeParamName("otp");
        props.getSms().setExpireMinutesParamName("minutes");

        SmsTemplate smsTemplate = mock(SmsTemplate.class);
        when(smsTemplate.getProperties()).thenReturn(new SmsProperties());
        when(smsTemplate.send(any(SmsRequest.class))).thenReturn(
                SmsResult.success("aliyun", SmsSupplier.ALIYUN, "biz-1", "req-1", 1)
        );
        ObjectProvider<SmsTemplate> presentProvider = mock(ObjectProvider.class);
        when(presentProvider.getIfAvailable()).thenReturn(smsTemplate);

        SmsOtpChannelSender sender = new SmsOtpChannelSender(presentProvider, props);
        sender.send("13800138000", "246810", 300);

        ArgumentCaptor<SmsRequest> reqCaptor = ArgumentCaptor.forClass(SmsRequest.class);
        verify(smsTemplate).send(reqCaptor.capture());
        SmsRequest sent = reqCaptor.getValue();
        assertThat(sent.getPhone()).isEqualTo("13800138000");
        assertThat(sent.getChannel()).isEqualTo("aliyun");
        assertThat(sent.getTemplateId()).isEqualTo("SMS_LOGIN_001");
        assertThat(sent.isUrgent()).isTrue();
        assertThat(sent.isSkipRateLimit()).isTrue();
        assertThat(sent.getParams().getMapParams()).containsEntry("otp", "246810").containsEntry("minutes", "5");

        when(smsTemplate.send(any(SmsRequest.class))).thenReturn(
                SmsResult.builder().success(false).channel("aliyun").rawCode("ERR").deliveryStatus(SmsDeliveryStatus.FAILED).build()
        );
        assertThatThrownBy(() -> sender.send("13800138000", "246810", 300))
                .isInstanceOf(BusinessException.class)
                .satisfies(ex -> assertThat(((BusinessException) ex).getCode())
                        .isEqualTo(ExtAuthOtpResultCode.OTP_DELIVERY_FAILED.getCode()));

        ObjectProvider<SmsTemplate> emptyProvider = mock(ObjectProvider.class);
        SmsOtpChannelSender missingSender = new SmsOtpChannelSender(emptyProvider, props);
        assertThatThrownBy(() -> missingSender.send("13800138000", "246810", 300))
                .isInstanceOf(BusinessException.class)
                .satisfies(ex -> assertThat(((BusinessException) ex).getCode())
                        .isEqualTo(ExtAuthOtpResultCode.OTP_DELIVERY_FAILED.getCode()));
    }

    @Test
    @DisplayName("EmailOtpChannelSender 应当对品牌名做 HTML 转义、同步发送 HTML，并在非生产支持 dev-log-only")
    @SuppressWarnings("unchecked")
    void shouldEscapeBrandNameSendHtmlSynchronouslyAndSupportDevLogOnly() {
        SolidExtAuthOtpProperties props = new SolidExtAuthOtpProperties();
        props.getEmail().setAccount("noreply");
        props.getEmail().setSubject("登录验证码");
        props.getEmail().setBrandName("<script>Ateng</script>");

        MailTemplate mailTemplate = mock(MailTemplate.class);
        when(mailTemplate.sendHtml(anyString(), anyString(), anyString(), anyString()))
                .thenReturn(MailSendResult.builder().success(true).build());
        ObjectProvider<MailTemplate> presentProvider = mock(ObjectProvider.class);
        when(presentProvider.getIfAvailable()).thenReturn(mailTemplate);

        MockEnvironment devEnv = new MockEnvironment().withProperty("dummy", "1");
        devEnv.setActiveProfiles("dev");

        EmailOtpChannelSender sender = new EmailOtpChannelSender(presentProvider, props, devEnv);
        sender.send("alice@example.com", "135790", 300);

        ArgumentCaptor<String> htmlCaptor = ArgumentCaptor.forClass(String.class);
        verify(mailTemplate).sendHtml(eq("noreply"), eq("alice@example.com"), eq("登录验证码"), htmlCaptor.capture());
        verify(mailTemplate, never()).sendHtmlAfterCommit(anyString(), anyString(), anyString());
        assertThat(htmlCaptor.getValue())
                .contains("&lt;script&gt;Ateng&lt;/script&gt;")
                .contains("135790")
                .contains("5 分钟")
                .doesNotContain("<script>");

        // 非生产开启 dev-log-only 无需 MailTemplate
        props.getEmail().setDevLogOnly(true);
        ObjectProvider<MailTemplate> emptyProvider = mock(ObjectProvider.class);
        EmailOtpChannelSender devLogSender = new EmailOtpChannelSender(emptyProvider, props, devEnv);
        devLogSender.send("alice@example.com", "135790", 300);

        // 生产开启 dev-log-only 抛 112007
        MockEnvironment prodEnv = new MockEnvironment();
        prodEnv.setActiveProfiles("prod");
        EmailOtpChannelSender prodBlockedSender = new EmailOtpChannelSender(emptyProvider, props, prodEnv);
        assertThatThrownBy(() -> prodBlockedSender.send("alice@example.com", "135790", 300))
                .isInstanceOf(BusinessException.class)
                .satisfies(ex -> assertThat(((BusinessException) ex).getCode())
                        .isEqualTo(ExtAuthOtpResultCode.OTP_DELIVERY_FAILED.getCode()));
    }
}
