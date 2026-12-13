package io.github.atengk.solid.ext.message.support;

import io.github.atengk.boot.sms.event.SmsChannelEvictEvent;
import io.github.atengk.boot.sms.model.SmsChannel;
import io.github.atengk.boot.sms.model.SmsParam;
import io.github.atengk.boot.sms.model.SmsRequest;
import io.github.atengk.boot.sms.model.SmsResult;
import io.github.atengk.boot.sms.model.SmsSupplier;
import io.github.atengk.boot.sms.template.SmsTemplate;
import io.github.atengk.solid.ext.message.entity.ExtMessageChannel;
import io.github.atengk.solid.ext.message.enums.ExtMessageResultCode;
import io.github.atengk.solid.ext.message.model.MessageChannelPublicConfig;
import io.github.atengk.solid.ext.message.model.MessageChannelSecretConfig;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.util.StringUtils;

import java.util.Collections;
import java.util.Map;

/**
 * 基于 {@code ateng-boot-sms} 的短信渠道直发与集群热驱逐适配器（仅当类路径引入 {@link SmsTemplate} 时装配）。
 *
 * @author Ateng
 * @since 2026-12-13
 */
public class SmsChannelFoundationAdapter implements SmsChannelClient {

    private final ObjectProvider<SmsTemplate> smsTemplateProvider;
    private final ApplicationEventPublisher eventPublisher;

    /**
     * 构造短信底座桥接适配器。
     *
     * @param smsTemplateProvider {@link SmsTemplate} 延迟提供器
     * @param eventPublisher      Spring 事件发布器
     */
    public SmsChannelFoundationAdapter(
            ObjectProvider<SmsTemplate> smsTemplateProvider,
            ApplicationEventPublisher eventPublisher
    ) {
        this.smsTemplateProvider = smsTemplateProvider;
        this.eventPublisher = eventPublisher;
    }

    @Override
    public ChannelDeliveryOutcome sendTestSms(
            String logicalChannelName,
            ExtMessageChannel channelEntity,
            MessageChannelPublicConfig publicConfig,
            MessageChannelSecretConfig secretConfig,
            String phone,
            String providerTemplateId,
            Map<String, String> variables
    ) {
        SmsTemplate smsTemplate = smsTemplateProvider.getIfAvailable();
        if (smsTemplate == null) {
            return new ChannelDeliveryOutcome(
                    false,
                    null,
                    String.valueOf(ExtMessageResultCode.MESSAGE_DELIVERY_FAILED.getCode()),
                    "短信底座 SmsTemplate 未装配，请检查 ateng.boot.sms.enabled 配置"
            );
        }

        SmsSupplier supplier = SmsSupplier.fromCode(publicConfig.getSupplier());
        long maxQuota = publicConfig.getDailyQuota() != null ? publicConfig.getDailyQuota() : 0L;
        SmsChannel channel = SmsChannel.builder()
                .name(StringUtils.hasText(logicalChannelName) ? logicalChannelName : "extmsg-test-sms")
                .supplier(supplier != null ? supplier : SmsSupplier.CUSTOM)
                .providerCode(publicConfig.getProviderCode())
                .accessKeyId(publicConfig.getAccessKeyId())
                .accessKeySecret(secretConfig.getAccessKeySecret())
                .signName(publicConfig.getSignName())
                .signId(publicConfig.getSignId())
                .extCode(publicConfig.getExtCode())
                .appId(publicConfig.getAppId())
                .region(publicConfig.getRegion())
                .endpoint(publicConfig.getEndpoint())
                .defaultTemplateId(publicConfig.getDefaultTemplateId())
                .statusCallback(publicConfig.getStatusCallback())
                .maxQuota(maxQuota)
                .build();

        String resolvedTemplateId = StringUtils.hasText(providerTemplateId)
                ? providerTemplateId.trim()
                : MessageContextSupport.trimToNull(publicConfig.getDefaultTemplateId());
        Map<String, String> safeVars = variables != null ? variables : Collections.emptyMap();

        SmsRequest.SmsRequestBuilder requestBuilder = SmsRequest.newBuilder(phone)
                .channel(channel.getName())
                .signName(publicConfig.getSignName())
                .params(SmsParam.ofMap(safeVars));
        if (resolvedTemplateId != null) {
            requestBuilder.templateId(resolvedTemplateId);
        }

        try {
            SmsResult result = smsTemplate.sendWithChannel(channel, requestBuilder.build());
            if (result == null) {
                return new ChannelDeliveryOutcome(
                        false,
                        null,
                        String.valueOf(ExtMessageResultCode.MESSAGE_DELIVERY_FAILED.getCode()),
                        "短信网关返回空结果"
                );
            }
            if (result.isSuccess()) {
                String receipt = StringUtils.hasText(result.getBizId()) ? result.getBizId() : result.getRequestId();
                return new ChannelDeliveryOutcome(true, receipt, null, null);
            }
            return new ChannelDeliveryOutcome(
                    false,
                    result.getRequestId(),
                    StringUtils.hasText(result.getRawCode())
                            ? result.getRawCode()
                            : String.valueOf(ExtMessageResultCode.MESSAGE_DELIVERY_FAILED.getCode()),
                    MessageContextSupport.sanitizeErrorMessage(result.getRawMessage())
            );
        } catch (Throwable ex) {
            return new ChannelDeliveryOutcome(
                    false,
                    null,
                    String.valueOf(ExtMessageResultCode.MESSAGE_DELIVERY_FAILED.getCode()),
                    MessageContextSupport.sanitizeErrorMessage(ex.getMessage())
            );
        }
    }

    @Override
    public void evictChannel(String logicalChannelName) {
        if (eventPublisher == null || !StringUtils.hasText(logicalChannelName)) {
            return;
        }
        eventPublisher.publishEvent(new SmsChannelEvictEvent(this, logicalChannelName.trim()));
    }
}
