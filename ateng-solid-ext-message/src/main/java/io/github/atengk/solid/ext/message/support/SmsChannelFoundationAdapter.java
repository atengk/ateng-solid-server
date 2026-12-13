package io.github.atengk.solid.ext.message.support;

import io.github.atengk.boot.core.exception.BusinessException;
import io.github.atengk.boot.sms.event.SmsChannelEvictEvent;
import io.github.atengk.boot.sms.exception.SmsBudgetExceededException;
import io.github.atengk.boot.sms.guard.DailyBudgetBreaker;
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
import org.springframework.util.CollectionUtils;
import org.springframework.util.StringUtils;

import java.util.Collections;
import java.util.List;
import java.util.Map;

/**
 * 基于 {@code ateng-boot-sms} 的短信渠道直发、单日成本预算熔断与集群热驱逐适配器（仅当引入 {@link SmsTemplate} 时装配）。
 *
 * @author Ateng
 * @since 2026-12-13
 */
public class SmsChannelFoundationAdapter implements SmsChannelClient {

    private final ObjectProvider<SmsTemplate> smsTemplateProvider;
    private final ObjectProvider<DailyBudgetBreaker> dailyBudgetBreakerProvider;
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
        this(smsTemplateProvider, null, eventPublisher);
    }

    /**
     * 构造包含单日预算熔断器的短信底座桥接适配器。
     *
     * @param smsTemplateProvider        {@link SmsTemplate} 延迟提供器
     * @param dailyBudgetBreakerProvider {@link DailyBudgetBreaker} 延迟提供器
     * @param eventPublisher             Spring 事件发布器
     */
    public SmsChannelFoundationAdapter(
            ObjectProvider<SmsTemplate> smsTemplateProvider,
            ObjectProvider<DailyBudgetBreaker> dailyBudgetBreakerProvider,
            ApplicationEventPublisher eventPublisher
    ) {
        this.smsTemplateProvider = smsTemplateProvider;
        this.dailyBudgetBreakerProvider = dailyBudgetBreakerProvider;
        this.eventPublisher = eventPublisher;
    }

    /**
     * 根据公开与敏感凭据构造底座 {@link SmsChannel} 模型。
     *
     * @param logicalChannelName 逻辑渠道名称（{@code extmsg:t{tenantId}:{channelCode}}）
     * @param publicConfig       公开配置
     * @param secretConfig       解密敏感凭据
     * @param providerTemplateId 厂商审核模板标识（用于注入参数顺序映射，可为空）
     * @param paramOrder         有序参数名列表（可为空）
     * @return 构建完成的 {@link SmsChannel}
     */
    public static SmsChannel buildSmsChannel(
            String logicalChannelName,
            MessageChannelPublicConfig publicConfig,
            MessageChannelSecretConfig secretConfig,
            String providerTemplateId,
            List<String> paramOrder
    ) {
        MessageChannelPublicConfig pub = publicConfig != null ? publicConfig : new MessageChannelPublicConfig();
        MessageChannelSecretConfig sec = secretConfig != null ? secretConfig : new MessageChannelSecretConfig();
        SmsSupplier supplier = SmsSupplier.fromCode(pub.getSupplier());
        long maxQuota = pub.getDailyQuota() != null ? pub.getDailyQuota() : 0L;

        SmsChannel.SmsChannelBuilder builder = SmsChannel.builder()
                .name(StringUtils.hasText(logicalChannelName) ? logicalChannelName : "extmsg-test-sms")
                .supplier(supplier != null ? supplier : SmsSupplier.CUSTOM)
                .providerCode(pub.getProviderCode())
                .accessKeyId(pub.getAccessKeyId())
                .accessKeySecret(sec.getAccessKeySecret())
                .signName(pub.getSignName())
                .signId(pub.getSignId())
                .extCode(pub.getExtCode())
                .appId(pub.getAppId())
                .region(pub.getRegion())
                .endpoint(pub.getEndpoint())
                .defaultTemplateId(pub.getDefaultTemplateId())
                .statusCallback(pub.getStatusCallback())
                .maxQuota(maxQuota);

        if (StringUtils.hasText(providerTemplateId) && !CollectionUtils.isEmpty(paramOrder)) {
            builder.templateParamOrders(Map.of(providerTemplateId.trim(), List.copyOf(paramOrder)));
        }
        return builder.build();
    }

    @Override
    public void checkDailyBudget(
            Long callerTenantId,
            String channelCode,
            long count,
            Long channelDailyQuota,
            long defaultTenantDailyQuota
    ) {
        if (count <= 0L) {
            return;
        }
        DailyBudgetBreaker breaker = resolveBudgetBreaker();
        if (breaker == null) {
            return;
        }
        long tenantQuota = Math.max(0L, defaultTenantDailyQuota);
        long channelQuota = channelDailyQuota != null && channelDailyQuota > 0L ? channelDailyQuota : 0L;
        long baseDailyMaxQuota = Math.max(0L, breaker.getDailyMaxQuota());
        long effectiveTenantQuota = tenantQuota > 0L ? tenantQuota : baseDailyMaxQuota;

        long safeTenant = callerTenantId != null ? callerTenantId : 0L;
        String safeCode = StringUtils.hasText(channelCode) ? channelCode.trim() : "default";
        String tenantScope = "extmsg:tenant:" + safeTenant;
        String channelScope = "extmsg:channel:" + safeTenant + ":" + safeCode;

        try {
            // 1. 优先校验更紧的配额维度（先渠道或先租户，防止一方超限导致另一方计数器虚增）
            if (channelQuota > 0L && (effectiveTenantQuota <= 0L || channelQuota <= effectiveTenantQuota)) {
                breaker.checkAndIncrement(channelScope, count, channelQuota);
                if (effectiveTenantQuota > 0L) {
                    breaker.checkAndIncrement(tenantScope, count, effectiveTenantQuota);
                }
            } else {
                if (effectiveTenantQuota > 0L) {
                    breaker.checkAndIncrement(tenantScope, count, effectiveTenantQuota);
                }
                if (channelQuota > 0L) {
                    breaker.checkAndIncrement(channelScope, count, channelQuota);
                }
            }
        } catch (SmsBudgetExceededException ex) {
            throw new BusinessException(
                    ExtMessageResultCode.MESSAGE_DAILY_QUOTA_EXCEEDED,
                    ex.getMessage(),
                    ex
            );
        }
    }

    @Override
    public ChannelDeliveryOutcome sendSms(
            String logicalChannelName,
            MessageChannelPublicConfig publicConfig,
            MessageChannelSecretConfig secretConfig,
            String phone,
            String providerTemplateId,
            List<String> paramOrder,
            Map<String, String> variables
    ) {
        return dispatchSmsInternal(
                logicalChannelName, publicConfig, secretConfig, phone, providerTemplateId, paramOrder, variables);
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
        return dispatchSmsInternal(
                logicalChannelName, publicConfig, secretConfig, phone, providerTemplateId, null, variables);
    }

    @Override
    public void evictChannel(String logicalChannelName) {
        if (eventPublisher == null || !StringUtils.hasText(logicalChannelName)) {
            return;
        }
        eventPublisher.publishEvent(new SmsChannelEvictEvent(this, logicalChannelName.trim()));
    }

    private ChannelDeliveryOutcome dispatchSmsInternal(
            String logicalChannelName,
            MessageChannelPublicConfig publicConfig,
            MessageChannelSecretConfig secretConfig,
            String phone,
            String providerTemplateId,
            List<String> paramOrder,
            Map<String, String> variables
    ) {
        SmsTemplate smsTemplate = smsTemplateProvider != null ? smsTemplateProvider.getIfAvailable() : null;
        if (smsTemplate == null) {
            return new ChannelDeliveryOutcome(
                    false,
                    null,
                    String.valueOf(ExtMessageResultCode.MESSAGE_DELIVERY_FAILED.getCode()),
                    "短信底座 SmsTemplate 未装配，请检查 ateng.boot.sms.enabled 配置"
            );
        }

        MessageChannelPublicConfig pub = publicConfig != null ? publicConfig : new MessageChannelPublicConfig();
        String resolvedTemplateId = StringUtils.hasText(providerTemplateId)
                ? providerTemplateId.trim()
                : MessageContextSupport.trimToNull(pub.getDefaultTemplateId());
        SmsChannel channel = buildSmsChannel(logicalChannelName, pub, secretConfig, resolvedTemplateId, paramOrder);
        Map<String, String> safeVars = variables != null ? variables : Collections.emptyMap();

        SmsRequest.SmsRequestBuilder requestBuilder = SmsRequest.newBuilder(phone)
                .channel(channel.getName())
                .signName(pub.getSignName())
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
        } catch (SmsBudgetExceededException ex) {
            throw new BusinessException(ExtMessageResultCode.MESSAGE_DAILY_QUOTA_EXCEEDED, ex.getMessage(), ex);
        } catch (Throwable ex) {
            return new ChannelDeliveryOutcome(
                    false,
                    null,
                    String.valueOf(ExtMessageResultCode.MESSAGE_DELIVERY_FAILED.getCode()),
                    MessageContextSupport.sanitizeErrorMessage(ex.getMessage())
            );
        }
    }

    private DailyBudgetBreaker resolveBudgetBreaker() {
        if (dailyBudgetBreakerProvider != null) {
            DailyBudgetBreaker supplied = dailyBudgetBreakerProvider.getIfAvailable();
            if (supplied != null) {
                return supplied;
            }
        }
        SmsTemplate smsTemplate = smsTemplateProvider != null ? smsTemplateProvider.getIfAvailable() : null;
        return smsTemplate != null ? smsTemplate.getDailyBudgetBreaker() : null;
    }
}
