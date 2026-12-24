package io.github.atengk.solid.ext.member.auth.sender;

import io.github.atengk.boot.core.exception.BusinessException;
import io.github.atengk.boot.sms.model.SmsParam;
import io.github.atengk.boot.sms.model.SmsRequest;
import io.github.atengk.boot.sms.model.SmsResult;
import io.github.atengk.boot.sms.template.SmsTemplate;
import io.github.atengk.solid.ext.member.api.properties.SolidExtMemberProperties;
import io.github.atengk.solid.ext.member.api.result.ExtMemberResultCode;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.util.StringUtils;

/**
 * 基于底座 {@link SmsTemplate} 的 C 端会员短信验证码外发适配器。
 *
 * @author Ateng
 * @since 2026-12-24
 */
@Slf4j
@RequiredArgsConstructor
public class AtengSmsTemplateMemberSmsSender implements MemberSmsSender {

    private final ObjectProvider<SmsTemplate> smsTemplateProvider;

    @Override
    public void send(String phone, String code, SolidExtMemberProperties.Sms smsProps) {
        SmsTemplate smsTemplate = smsTemplateProvider != null ? smsTemplateProvider.getIfAvailable() : null;
        if (smsTemplate == null) {
            log.warn("未装配可用的 SmsTemplate Bean，无法发送 C 端短信验证码: channel={}", smsProps.getChannel());
            throw new BusinessException(ExtMemberResultCode.SMS_SEND_FAILED);
        }
        String codeParamName = StringUtils.hasText(smsProps.getCodeParamName())
                ? smsProps.getCodeParamName().trim()
                : "code";
        SmsParam params = SmsParam.of(codeParamName, code);
        if (StringUtils.hasText(smsProps.getExpireMinutesParamName())) {
            int minutes = Math.max(1, (smsProps.getExpireSeconds() + 59) / 60);
            params.add(smsProps.getExpireMinutesParamName().trim(), String.valueOf(minutes));
        }

        // 跳过底座通用限流：会员短信已由 MemberSmsOtpStore 执行场景隔离冷却与分级配额
        SmsRequest request = SmsRequest.builder()
                .phone(phone)
                .channel(trimToNull(smsProps.getChannel()))
                .templateId(trimToNull(smsProps.getTemplateId()))
                .params(params)
                .urgent(true)
                .skipRateLimit(true)
                .build();
        SmsResult result = smsTemplate.send(request);
        if (result == null || !result.isSuccess()) {
            String errMsg = result != null && StringUtils.hasText(result.getRawMessage())
                    ? result.getRawMessage()
                    : (result != null && StringUtils.hasText(result.getRawCode()) ? result.getRawCode() : "未知错误");
            log.warn("C 端短信验证码发送未成功: channel={}, errMsg={}", smsProps.getChannel(), errMsg);
            throw new BusinessException(ExtMemberResultCode.SMS_SEND_FAILED);
        }
    }

    private static String trimToNull(String value) {
        if (!StringUtils.hasText(value)) {
            return null;
        }
        String trimmed = value.trim();
        return trimmed.isEmpty() ? null : trimmed;
    }
}
