package io.github.atengk.solid.ext.auth.otp.sender;

import io.github.atengk.boot.core.exception.BusinessException;
import io.github.atengk.boot.sms.model.SmsParam;
import io.github.atengk.boot.sms.model.SmsRequest;
import io.github.atengk.boot.sms.model.SmsResult;
import io.github.atengk.boot.sms.properties.SmsProperties;
import io.github.atengk.boot.sms.template.SmsTemplate;
import io.github.atengk.solid.ext.auth.otp.enums.ExtAuthOtpResultCode;
import io.github.atengk.solid.ext.auth.otp.enums.OtpChannel;
import io.github.atengk.solid.ext.auth.otp.properties.SolidExtAuthOtpProperties;
import io.github.atengk.solid.ext.auth.otp.support.OtpTargetNormalizer;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.util.StringUtils;

/**
 * 短信验证码同步发信适配器：弱注入底座 {@link SmsTemplate} 纯发信能力，完全解耦底座验证码存储与频控体系。
 *
 * @author Ateng
 * @since 2026-12-07
 */
@Slf4j
@RequiredArgsConstructor
public class SmsOtpChannelSender implements OtpChannelSender {

    private static final String DEFAULT_CODE_PARAM_NAME = "code";
    private static final String MOCK_CHANNEL_NAME = "mock";

    private final ObjectProvider<SmsTemplate> smsTemplateProvider;
    private final SolidExtAuthOtpProperties otpProperties;

    @Override
    public OtpChannel getChannel() {
        return OtpChannel.SMS;
    }

    @Override
    public void send(String normalizedTarget, String code, int expireSeconds) {
        SmsTemplate smsTemplate = smsTemplateProvider.getIfAvailable();
        String maskedTarget = OtpTargetNormalizer.maskTarget(OtpChannel.SMS, normalizedTarget);
        if (smsTemplate == null) {
            log.warn("短信发送底座 SmsTemplate 未装配，无法投递验证码: target={}", maskedTarget);
            throw new BusinessException(ExtAuthOtpResultCode.OTP_DELIVERY_FAILED);
        }

        SolidExtAuthOtpProperties.Sms smsConfig = otpProperties.getSms();
        String codeParamName = StringUtils.hasText(smsConfig.getCodeParamName())
                ? smsConfig.getCodeParamName().trim()
                : DEFAULT_CODE_PARAM_NAME;
        SmsParam params = SmsParam.of(codeParamName, code);
        long expireMinutes = Math.max(1L, (expireSeconds + 59L) / 60L);
        if (StringUtils.hasText(smsConfig.getExpireMinutesParamName())) {
            params.add(smsConfig.getExpireMinutesParamName().trim(), String.valueOf(expireMinutes));
        }

        String channelName = StringUtils.hasText(smsConfig.getChannel()) ? smsConfig.getChannel().trim() : null;
        String templateId = StringUtils.hasText(smsConfig.getTemplateId()) ? smsConfig.getTemplateId().trim() : null;
        String fallbackContent = (!StringUtils.hasText(templateId) && isEffectiveMockChannel(smsTemplate, channelName))
                ? "您的登录验证码为 " + code + "，有效期 " + expireMinutes + " 分钟，请勿泄露。"
                : null;

        SmsRequest request = SmsRequest.builder()
                .phone(normalizedTarget)
                .channel(channelName)
                .templateId(templateId)
                .params(params)
                .content(fallbackContent)
                .urgent(true)
                .skipRateLimit(true)
                .build();

        try {
            SmsResult result = smsTemplate.send(request);
            if (result == null || !result.isSuccess()) {
                log.warn("短信验证码发信返回失败回执: target={}, channel={}, rawCode={}",
                        maskedTarget,
                        result != null ? result.getChannel() : channelName,
                        result != null ? result.getRawCode() : "null");
                throw new BusinessException(ExtAuthOtpResultCode.OTP_DELIVERY_FAILED);
            }
        } catch (BusinessException ex) {
            if (ExtAuthOtpResultCode.OTP_DELIVERY_FAILED.getCode().equals(ex.getCode())) {
                throw ex;
            }
            log.warn("短信验证码发信触发底座异常: target={}, message={}", maskedTarget, ex.getMessage());
            throw new BusinessException(ExtAuthOtpResultCode.OTP_DELIVERY_FAILED, ex);
        } catch (RuntimeException ex) {
            log.warn("短信验证码发信失败: target={}, message={}", maskedTarget, ex.getMessage());
            throw new BusinessException(ExtAuthOtpResultCode.OTP_DELIVERY_FAILED, ex);
        }
    }

    private static boolean isEffectiveMockChannel(SmsTemplate smsTemplate, String overrideChannel) {
        if (StringUtils.hasText(overrideChannel)) {
            return MOCK_CHANNEL_NAME.equalsIgnoreCase(overrideChannel);
        }
        SmsProperties props = smsTemplate.getProperties();
        return props != null && MOCK_CHANNEL_NAME.equalsIgnoreCase(props.getDefaultChannel());
    }
}
