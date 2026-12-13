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
 * 基于 {@code ateng-boot-mail} 的 SMTP 连通性探测、正式邮件投递与集群热驱逐适配器（仅当引入 {@link MailTemplate} 时装配）。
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

    /**
     * 根据公开与敏感凭据构造底座 {@link MailAccount} 域对象。
     *
     * @param logicalAccountName 逻辑账号名称（{@code extmsg:t{tenantId}:{channelCode}}）
     * @param publicConfig       公开配置
     * @param secretConfig       解密敏感凭据
     * @return 构建完成的 {@link MailAccount}
     */
    public static MailAccount buildMailAccount(
            String logicalAccountName,
            MessageChannelPublicConfig publicConfig,
            MessageChannelSecretConfig secretConfig
    ) {
        MessageChannelPublicConfig pub = publicConfig != null ? publicConfig : new MessageChannelPublicConfig();
        MessageChannelSecretConfig sec = secretConfig != null ? secretConfig : new MessageChannelSecretConfig();
        return MailAccount.builder()
                .name(StringUtils.hasText(logicalAccountName) ? logicalAccountName : "extmsg-test-mail")
                .host(pub.getHost())
                .port(pub.getPort() != null ? pub.getPort() : 465)
                .username(pub.getUsername())
                .password(sec.getPassword())
                .authMode(resolveAuthMode(pub.getAuthMode()))
                .accessToken(sec.getAccessToken())
                .sslTrust(pub.getSslTrust())
                .protocol(StringUtils.hasText(pub.getProtocol()) ? pub.getProtocol() : "smtp")
                .ssl(pub.getSsl() == null || pub.getSsl())
                .starttls(Boolean.TRUE.equals(pub.getStarttls()))
                .defaultFrom(pub.getDefaultFrom())
                .defaultFromName(pub.getDefaultFromName())
                .archiveBcc(pub.getArchiveBcc())
                .build();
    }

    @Override
    public SmsChannelClient.ChannelDeliveryOutcome sendMail(
            String logicalAccountName,
            MessageChannelPublicConfig publicConfig,
            MessageChannelSecretConfig secretConfig,
            String toEmail,
            String subject,
            String content,
            boolean html
    ) {
        MailTemplate mailTemplate = mailTemplateProvider != null ? mailTemplateProvider.getIfAvailable() : null;
        if (mailTemplate == null) {
            return new SmsChannelClient.ChannelDeliveryOutcome(
                    false,
                    null,
                    String.valueOf(ExtMessageResultCode.MESSAGE_DELIVERY_FAILED.getCode()),
                    "邮件底座 MailTemplate 未装配，请检查 ateng.boot.mail.enabled 配置"
            );
        }

        MessageChannelPublicConfig pub = publicConfig != null ? publicConfig : new MessageChannelPublicConfig();
        MailAccount account = buildMailAccount(logicalAccountName, pub, secretConfig);
        String safeSubject = MailMessage.sanitizeHeaderText(
                StringUtils.hasText(subject) ? subject : "系统通知");
        String effectiveFrom = StringUtils.hasText(pub.getDefaultFrom())
                ? pub.getDefaultFrom()
                : pub.getUsername();

        MailMessage mailMessage = MailMessage.builder()
                .account(account.getName())
                .from(effectiveFrom)
                .fromName(pub.getDefaultFromName())
                .to(List.of(toEmail.trim()))
                .subject(safeSubject)
                .text(content != null ? content : "")
                .html(html)
                .build();

        try {
            // 直传配置绑定瞬态 Sender 或复用动态账号供给器（优先走明确的最新凭证直投，避免旧缓存瞬时残留）
            MailAccount boundAccount = account.withSender(
                    MailAccountRegistry.createSender(account, mailTemplate.getProperties())
            );
            MailSendResult sendResult = mailTemplate.sendWithAccount(boundAccount, mailMessage);
            return convertResult(sendResult);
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
    public SmsChannelClient.ChannelDeliveryOutcome testConnectionOrSend(
            String logicalAccountName,
            ExtMessageChannel channelEntity,
            MessageChannelPublicConfig publicConfig,
            MessageChannelSecretConfig secretConfig,
            String testReceiver,
            String testSubject,
            String testContent
    ) {
        MailTemplate mailTemplate = mailTemplateProvider != null ? mailTemplateProvider.getIfAvailable() : null;
        if (mailTemplate == null) {
            return new SmsChannelClient.ChannelDeliveryOutcome(
                    false,
                    null,
                    String.valueOf(ExtMessageResultCode.MESSAGE_DELIVERY_FAILED.getCode()),
                    "邮件底座 MailTemplate 未装配，请检查 ateng.boot.mail.enabled 配置"
            );
        }

        MessageChannelPublicConfig pub = publicConfig != null ? publicConfig : new MessageChannelPublicConfig();
        MailAccount account = buildMailAccount(logicalAccountName, pub, secretConfig);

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
            String effectiveFrom = StringUtils.hasText(pub.getDefaultFrom())
                    ? pub.getDefaultFrom()
                    : pub.getUsername();

            MailMessage mailMessage = MailMessage.builder()
                    .account(boundAccount.getName())
                    .from(effectiveFrom)
                    .fromName(pub.getDefaultFromName())
                    .to(List.of(testReceiver.trim()))
                    .subject(subject)
                    .text(content)
                    .html(false)
                    .build();

            MailSendResult sendResult = mailTemplate.sendWithAccount(boundAccount, mailMessage);
            return convertResult(sendResult);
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

    private static SmsChannelClient.ChannelDeliveryOutcome convertResult(MailSendResult sendResult) {
        if (sendResult != null && sendResult.isSuccess()) {
            return new SmsChannelClient.ChannelDeliveryOutcome(true, sendResult.getMessageId(), null, null);
        }
        return new SmsChannelClient.ChannelDeliveryOutcome(
                false,
                sendResult != null ? sendResult.getMessageId() : null,
                String.valueOf(ExtMessageResultCode.MESSAGE_DELIVERY_FAILED.getCode()),
                "邮件发送失败"
        );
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
