package io.github.atengk.solid.ext.message.provider;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import io.github.atengk.boot.core.context.TenantContextHolder;
import io.github.atengk.boot.sms.model.SmsChannel;
import io.github.atengk.boot.sms.registry.SmsChannelProvider;
import io.github.atengk.solid.common.spi.message.MessageChannelType;
import io.github.atengk.solid.ext.message.entity.ExtMessageChannel;
import io.github.atengk.solid.ext.message.mapper.ExtMessageChannelMapper;
import io.github.atengk.solid.ext.message.model.MessageChannelPublicConfig;
import io.github.atengk.solid.ext.message.model.MessageChannelSecretConfig;
import io.github.atengk.solid.ext.message.support.MessageChannelCodec;
import io.github.atengk.solid.ext.message.support.MessageContextSupport;
import io.github.atengk.solid.ext.message.support.SmsChannelFoundationAdapter;
import lombok.RequiredArgsConstructor;

/**
 * 基于数据库 {@code ext_message_channel} 按需加载的多租户动态短信渠道供给器。
 * <p>
 * 严格限定仅响应 {@code extmsg:t{tenantId}:{channelCode}} 逻辑命名空间，
 * 任何非本命名空间的名称（含静态 YAML 渠道与 {@code ext-auth-otp} 渠道）一律立即返回 {@code null}。
 * </p>
 *
 * @author Ateng
 * @since 2026-12-13
 */
@RequiredArgsConstructor
public class DynamicSmsChannelProvider implements SmsChannelProvider {

    private final ExtMessageChannelMapper channelMapper;
    private final MessageChannelCodec channelCodec;

    /**
     * 按规范逻辑渠道名懒加载启用态短信渠道配置与内存解密凭据。
     *
     * @param channelName 逻辑渠道名称
     * @return 短信渠道领域对象；命名不匹配、渠道不存在或已停用时返回 {@code null}
     */
    @Override
    public SmsChannel loadChannel(String channelName) {
        MessageContextSupport.LogicalChannelKey key = MessageContextSupport.parseLogicalChannelName(channelName);
        if (key == null) {
            return null;
        }
        ExtMessageChannel entity = TenantContextHolder.runWithTenant(key.tenantId(), () ->
                channelMapper.selectOne(
                        new LambdaQueryWrapper<ExtMessageChannel>()
                                .eq(ExtMessageChannel::getTenantId, key.tenantId())
                                .eq(ExtMessageChannel::getChannelCode, key.channelCode())
                                .eq(ExtMessageChannel::getChannelType, MessageChannelType.SMS.name())
                                .eq(ExtMessageChannel::getStatus, 0)
                )
        );
        if (entity == null) {
            return null;
        }
        MessageChannelPublicConfig publicConfig = channelCodec.deserializePublicConfig(entity.getPublicConfigJson());
        MessageChannelSecretConfig secretConfig = channelCodec.deserializeSecretConfig(entity.getSecretConfigJson());
        return SmsChannelFoundationAdapter.buildSmsChannel(
                channelName.trim(), publicConfig, secretConfig, null, null);
    }
}
