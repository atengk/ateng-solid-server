package io.github.atengk.solid.ext.message.support;

import io.github.atengk.boot.mail.event.MailAccountEvictEvent;
import io.github.atengk.boot.mail.model.AuthMode;
import io.github.atengk.boot.mail.model.MailAccount;
import io.github.atengk.boot.mail.model.MailMessage;
import io.github.atengk.boot.mail.model.MailSendResult;
import io.github.atengk.boot.mail.registry.MailAccountRegistry;
import io.github.atengk.boot.mail.template.MailTemplate;
import io.github.atengk.solid.ext.message.entity.ExtMessageChannel;
import io.github.atengk.solid.ext.message.enums.ExtMessageResultCode;
import io.github.atengk.solid.ext.message.model.MessageChannelPublicConfig;
import io.github.atengk.solid.ext.message.model.MessageChannelSecretConfig;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.util.StringUtils;

import java.util.List;

/**
 * 基于 {@code ateng-boot-mail} 的 SMTP 连通性探测、直发测试与集群热驱逐适配器（仅当引入 {@link MailTemplate} 时装配）。
 *
 * @author Ateng
 * @since 2026-12-13
 */
public class MailChannelFoundationAdapter implements MailChannelClient {

    private final ObjectProvider<MailTemplate> mailTemplateProvider;
    private final ApplicationEventPublisher eventPublisher;

    /**
     * 构造邮件底座桥接适配器。
     *
     * @param mailTemplateProvider {@link MailTemplate} 延迟提供器
     * @param eventPublisher       Spring 事件发布器
     */
    public MailChannelFoundationAdapter(
            ObjectProvider<MailTemplate> mailTemplateProvider,
            ApplicationEventPublisher eventPublisher
    ) {
        this.mailTemplateProvider = mailTemplateProvider;
        this.eventPublisher = eventPublisher;
    }

    @Override
    public SmsChannelClient.ChannelDeliveryOutcome testConnectionOrSend(
            String logicalAccountName,
            ExtMessageChannel channelEntity,
            MessageChannelPublicConfig publicConfig,
            MessageChannelSecretConfig secretConfig,
            String testReceiver,
            String testSubject,
            String testContent
    ) {
        MailTemplate mailTemplate = mailTemplateProvider.getIfAvailable();
        if (mailTemplate == null) {
            return new SmsChannelClient.ChannelDeliveryOutcome(
                    false,
                    null,
                    String.valueOf(ExtMessageResultCode.MESSAGE_DELIVERY_FAILED.getCode()),
                    "邮件底座 MailTemplate 未装配，请检查 ateng.boot.mail.enabled 配置"
            );
        }

        AuthMode authMode = resolveAuthMode(publicConfig.getAuthMode());
        MailAccount account = MailAccount.builder()
                .name(StringUtils.hasText(logicalAccountName) ? logicalAccountName : "extmsg-test-mail")
                .host(publicConfig.getHost())
                .port(publicConfig.getPort() != null ? publicConfig.getPort() : 465)
                .username(publicConfig.getUsername())
                .password(secretConfig.getPassword())
                .authMode(authMode)
                .accessToken(secretConfig.getAccessToken())
                .sslTrust(publicConfig.getSslTrust())
                .protocol(StringUtils.hasText(publicConfig.getProtocol()) ? publicConfig.getProtocol() : "smtp")
                .ssl(publicConfig.getSsl() == null || publicConfig.getSsl())
                .starttls(Boolean.TRUE.equals(publicConfig.getStarttls()))
                .defaultFrom(publicConfig.getDefaultFrom())
                .defaultFromName(publicConfig.getDefaultFromName())
                .archiveBcc(publicConfig.getArchiveBcc())
                .build();

        try {
            if (!StringUtils.hasText(testReceiver)) {
                mailTemplate.testConnectionOrThrow(account);
                return new SmsChannelClient.ChannelDeliveryOutcome(true, null, null, null);
            }

            // 注意：MailTemplate#sendWithAccount 要求 account.getSender() 非空；绑定临时 Sender 避免污染 LRU 缓存
            MailAccount boundAccount = account.withSender(
                    MailAccountRegistry.createSender(account, mailTemplate.getProperties())
            );
            String subject = StringUtils.hasText(testSubject)
                    ? MailMessage.sanitizeHeaderText(testSubject)
                    : "消息中心渠道连通性测试";
            String content = StringUtils.hasText(testContent)
                    ? testContent
                    : "此邮件由 Ateng Solid 消息中心发出，用于验证 SMTP 邮件渠道配置与投递连通性。";
            String effectiveFrom = StringUtils.hasText(publicConfig.getDefaultFrom())
                    ? publicConfig.getDefaultFrom()
                    : publicConfig.getUsername();

            MailMessage mailMessage = MailMessage.builder()
                    .account(boundAccount.getName())
                    .from(effectiveFrom)
                    .fromName(publicConfig.getDefaultFromName())
                    .to(List.of(testReceiver.trim()))
                    .subject(subject)
                    .text(content)
                    .html(false)
                    .build();

            MailSendResult sendResult = mailTemplate.sendWithAccount(boundAccount, mailMessage);
            if (sendResult != null && sendResult.isSuccess()) {
                return new SmsChannelClient.ChannelDeliveryOutcome(true, sendResult.getMessageId(), null, null);
            }
            return new SmsChannelClient.ChannelDeliveryOutcome(
                    false,
                    sendResult != null ? sendResult.getMessageId() : null,
                    String.valueOf(ExtMessageResultCode.MESSAGE_DELIVERY_FAILED.getCode()),
                    "邮件发送失败"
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

    @Override
    public void evictAccount(String logicalAccountName) {
        if (eventPublisher == null || !StringUtils.hasText(logicalAccountName)) {
            return;
        }
        eventPublisher.publishEvent(new MailAccountEvictEvent(this, logicalAccountName.trim()));
    }

    private static AuthMode resolveAuthMode(String rawAuthMode) {
        if (!StringUtils.hasText(rawAuthMode)) {
            return AuthMode.AUTO;
        }
        try {
            return AuthMode.valueOf(rawAuthMode.trim().toUpperCase());
        } catch (IllegalArgumentException ex) {
            return AuthMode.AUTO;
        }
    }
}
