package io.github.atengk.solid.ext.message.support;

import io.github.atengk.boot.notification.channel.NotificationChannel;
import io.github.atengk.boot.notification.model.CardButton;
import io.github.atengk.boot.notification.model.CardButtonOrientation;
import io.github.atengk.boot.notification.model.CardButtonType;
import io.github.atengk.boot.notification.model.CardColor;
import io.github.atengk.boot.notification.model.CardMessage;
import io.github.atengk.boot.notification.model.MarkdownMessage;
import io.github.atengk.boot.notification.model.NotificationMessage;
import io.github.atengk.boot.notification.model.NotificationSendResult;
import io.github.atengk.boot.notification.model.Platform;
import io.github.atengk.boot.notification.model.TextMessage;
import io.github.atengk.boot.notification.template.NotificationOperations;
import io.github.atengk.solid.common.spi.message.MessageChannelType;
import io.github.atengk.solid.ext.message.enums.ExtMessageResultCode;
import io.github.atengk.solid.ext.message.enums.MessageContentType;
import io.github.atengk.solid.ext.message.model.MessageCardConfig;
import io.github.atengk.solid.ext.message.model.MessageChannelPublicConfig;
import io.github.atengk.solid.ext.message.model.MessageChannelSecretConfig;
import org.springframework.util.CollectionUtils;
import org.springframework.util.StringUtils;

import java.time.Duration;
import java.util.List;
import java.util.Locale;

/**
 * 协同群机器人通道构造、多体裁消息拼装与底座投递通用辅助工具。
 *
 * @author Ateng
 * @since 2026-12-13
 */
public final class MessageRobotDispatchSupport {

    private static final String DEFAULT_ROBOT_SUBJECT = "消息通知";

    private MessageRobotDispatchSupport() {
    }

    /**
     * 校验 Webhook 安全性后构造 {@link NotificationChannel} 运行时渠道对象。
     *
     * @param logicalName   逻辑渠道名称（{@code extmsg:t{tenantId}:{channelCode}}）
     * @param channelType   通道类型（WECOM / DINGTALK / FEISHU）
     * @param publicConfig  公开配置
     * @param secretConfig  解密凭据配置
     * @param securityGuard Webhook 出站 SSRF 与白名单守卫
     * @return 校验通过的 {@link NotificationChannel}
     */
    public static NotificationChannel buildNotificationChannel(
            String logicalName,
            MessageChannelType channelType,
            MessageChannelPublicConfig publicConfig,
            MessageChannelSecretConfig secretConfig,
            MessageWebhookSecurityGuard securityGuard
    ) {
        MessageChannelPublicConfig pub = publicConfig != null ? publicConfig : new MessageChannelPublicConfig();
        MessageChannelSecretConfig sec = secretConfig != null ? secretConfig : new MessageChannelSecretConfig();
        String validatedWebhook = securityGuard != null
                ? securityGuard.validateWebhookUrl(sec.getWebhookUrl())
                : MessageContextSupport.trimToNull(sec.getWebhookUrl());

        Platform platform = Platform.fromCode(channelType.name());
        NotificationChannel.NotificationChannelBuilder builder = NotificationChannel.builder()
                .name(logicalName)
                .platform(platform)
                .webhook(validatedWebhook)
                .secret(channelType == MessageChannelType.WECOM ? null : sec.getWebhookSecret());
        if (pub.getPermitsPerMinute() != null) {
            builder.permitsPerMinute(pub.getPermitsPerMinute());
        }
        if (pub.getBurstPermitsPerSecond() != null) {
            builder.burstPermitsPerSecond(pub.getBurstPermitsPerSecond());
        }
        if (pub.getConnectTimeoutMs() != null) {
            builder.connectTimeout(Duration.ofMillis(pub.getConnectTimeoutMs()));
        }
        if (pub.getReadTimeoutMs() != null) {
            builder.readTimeout(Duration.ofMillis(pub.getReadTimeoutMs()));
        }
        return builder.build();
    }

    /**
     * 根据渲染完成的正文体裁、卡片配置与受控 {@code @} 提醒列表组装 {@link NotificationMessage}。
     *
     * @param contentType     正文体裁（TEXT / MARKDOWN / CARD）
     * @param renderedSubject 渲染后标题
     * @param renderedContent 渲染后正文内容
     * @param renderedCard    渲染后交互卡片扩展配置（CARD 时使用）
     * @param mentionMobiles  需提醒的手机号列表
     * @param mentionUserIds  需提醒的用户标识列表
     * @param mentionAll      是否触发全员提醒（调用方须已完成权限校验）
     * @return 构建完成的协同通知消息对象
     */
    public static NotificationMessage buildNotificationMessage(
            MessageContentType contentType,
            String renderedSubject,
            String renderedContent,
            MessageCardConfig renderedCard,
            List<String> mentionMobiles,
            List<String> mentionUserIds,
            boolean mentionAll
    ) {
        MessageContentType effectiveType = contentType != null ? contentType : MessageContentType.TEXT;
        String safeSubject = StringUtils.hasText(renderedSubject) ? renderedSubject : DEFAULT_ROBOT_SUBJECT;
        NotificationMessage message;

        if (effectiveType == MessageContentType.MARKDOWN) {
            message = MarkdownMessage.of(safeSubject, renderedContent);
        } else if (effectiveType == MessageContentType.CARD) {
            CardMessage card = CardMessage.of(safeSubject, renderedContent);
            if (renderedCard != null) {
                card.headerColor(parseEnumOrDefault(renderedCard.getHeaderColor(), CardColor.class, CardColor.BLUE))
                        .btnOrientation(parseEnumOrDefault(
                                renderedCard.getBtnOrientation(),
                                CardButtonOrientation.class,
                                CardButtonOrientation.VERTICAL
                        ));
                if (StringUtils.hasText(renderedCard.getMainImageUrl())) {
                    card.mainImageUrl(renderedCard.getMainImageUrl());
                }
                if (StringUtils.hasText(renderedCard.getSingleActionUrl())) {
                    card.singleAction(renderedCard.getSingleActionText(), renderedCard.getSingleActionUrl());
                }
                if (!CollectionUtils.isEmpty(renderedCard.getButtons())) {
                    for (MessageCardConfig.CardButtonItem item : renderedCard.getButtons()) {
                        if (item != null && StringUtils.hasText(item.getText()) && StringUtils.hasText(item.getUrl())) {
                            CardButtonType buttonType = parseEnumOrDefault(
                                    item.getType(), CardButtonType.class, CardButtonType.DEFAULT);
                            card.button(CardButton.of(item.getText(), item.getUrl(), buttonType));
                        }
                    }
                }
            }
            message = card;
        } else {
            message = TextMessage.of(renderedContent);
        }

        if (mentionAll) {
            message.atAll(true);
        }
        if (!CollectionUtils.isEmpty(mentionMobiles)) {
            message.atMobiles(mentionMobiles);
        }
        if (!CollectionUtils.isEmpty(mentionUserIds)) {
            message.atUserIds(mentionUserIds);
        }
        return message;
    }

    /**
     * 执行协同群机器人消息同步直调并归一化回执摘要。
     *
     * @param operations 协同通知底座门面
     * @param channel    通知渠道运行时配置
     * @param message    通知消息体
     * @return 统一渠道投递结果摘要
     */
    public static SmsChannelClient.ChannelDeliveryOutcome dispatchRobot(
            NotificationOperations operations,
            NotificationChannel channel,
            NotificationMessage message
    ) {
        if (operations == null) {
            return new SmsChannelClient.ChannelDeliveryOutcome(
                    false,
                    null,
                    String.valueOf(ExtMessageResultCode.MESSAGE_DELIVERY_FAILED.getCode()),
                    "协同通知底座未装配，请检查 ateng.boot.notification.enabled 配置"
            );
        }
        try {
            NotificationSendResult result = operations.send(channel, message);
            if (result != null && result.isSuccess()) {
                return new SmsChannelClient.ChannelDeliveryOutcome(true, result.getMessageId(), null, null);
            }
            return new SmsChannelClient.ChannelDeliveryOutcome(
                    false,
                    result != null ? result.getMessageId() : null,
                    String.valueOf(ExtMessageResultCode.MESSAGE_DELIVERY_FAILED.getCode()),
                    result != null
                            ? MessageContextSupport.sanitizeErrorMessage(result.getErrorMessage())
                            : "群机器人网关返回空结果"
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

    private static <E extends Enum<E>> E parseEnumOrDefault(String raw, Class<E> enumType, E defaultVal) {
        String trimmed = MessageContextSupport.trimToNull(raw);
        if (trimmed == null) {
            return defaultVal;
        }
        try {
            return Enum.valueOf(enumType, trimmed.toUpperCase(Locale.ROOT));
        } catch (IllegalArgumentException ex) {
            return defaultVal;
        }
    }
}
