package io.github.atengk.solid.ext.message.provider;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import io.github.atengk.boot.core.context.TenantContextHolder;
import io.github.atengk.boot.notification.channel.NotificationChannel;
import io.github.atengk.boot.notification.channel.NotificationChannelProvider;
import io.github.atengk.solid.common.spi.message.MessageChannelType;
import io.github.atengk.solid.ext.message.entity.ExtMessageChannel;
import io.github.atengk.solid.ext.message.mapper.ExtMessageChannelMapper;
import io.github.atengk.solid.ext.message.model.MessageChannelPublicConfig;
import io.github.atengk.solid.ext.message.model.MessageChannelSecretConfig;
import io.github.atengk.solid.ext.message.support.MessageChannelCodec;
import io.github.atengk.solid.ext.message.support.MessageContextSupport;
import io.github.atengk.solid.ext.message.support.MessageRobotDispatchSupport;
import io.github.atengk.solid.ext.message.support.MessageWebhookSecurityGuard;
import lombok.RequiredArgsConstructor;

import java.util.List;

/**
 * 基于数据库 {@code ext_message_channel} 按需加载的多租户协同群机器人动态渠道供给器。
 * <p>
 * 严格限定仅响应 {@code extmsg:t{tenantId}:{channelCode}} 逻辑命名空间，
 * 且仅允许企微/钉钉/飞书通道类型；反序列化解密 Webhook 地址前再次强制经由
 * {@link MessageWebhookSecurityGuard} 执行 HTTPS、白名单与 DNS/SSRF 防护复验。
 * </p>
 *
 * @author Ateng
 * @since 2026-12-13
 */
@RequiredArgsConstructor
public class DynamicNotificationChannelProvider implements NotificationChannelProvider {

    private static final List<String> ROBOT_CHANNEL_TYPES = List.of(
            MessageChannelType.WECOM.name(),
            MessageChannelType.DINGTALK.name(),
            MessageChannelType.FEISHU.name()
    );

    private final ExtMessageChannelMapper channelMapper;
    private final MessageChannelCodec channelCodec;
    private final MessageWebhookSecurityGuard webhookSecurityGuard;

    /**
     * 按规范逻辑渠道名懒加载启用态协同群机器人渠道运行时配置。
     *
     * @param channelName 逻辑渠道名称
     * @return 群机器人通道对象；命名不匹配、渠道不存在或已停用时返回 {@code null}
     */
    @Override
    public NotificationChannel loadChannel(String channelName) {
        MessageContextSupport.LogicalChannelKey key = MessageContextSupport.parseLogicalChannelName(channelName);
        if (key == null) {
            return null;
        }
        ExtMessageChannel entity = TenantContextHolder.runWithTenant(key.tenantId(), () ->
                channelMapper.selectOne(
                        new LambdaQueryWrapper<ExtMessageChannel>()
                                .eq(ExtMessageChannel::getTenantId, key.tenantId())
                                .eq(ExtMessageChannel::getChannelCode, key.channelCode())
                                .in(ExtMessageChannel::getChannelType, ROBOT_CHANNEL_TYPES)
                                .eq(ExtMessageChannel::getStatus, 0)
                )
        );
        if (entity == null) {
            return null;
        }
        MessageChannelType channelType = MessageContextSupport.parseChannelTypeStrict(entity.getChannelType());
        MessageChannelPublicConfig publicConfig = channelCodec.deserializePublicConfig(entity.getPublicConfigJson());
        MessageChannelSecretConfig secretConfig = channelCodec.deserializeSecretConfig(entity.getSecretConfigJson());
        return MessageRobotDispatchSupport.buildNotificationChannel(
                channelName.trim(), channelType, publicConfig, secretConfig, webhookSecurityGuard);
    }
}
