package io.github.atengk.solid.ext.message.provider;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import io.github.atengk.boot.core.context.TenantContextHolder;
import io.github.atengk.boot.mail.model.MailAccount;
import io.github.atengk.boot.mail.provider.MailAccountProvider;
import io.github.atengk.solid.common.spi.message.MessageChannelType;
import io.github.atengk.solid.ext.message.entity.ExtMessageChannel;
import io.github.atengk.solid.ext.message.mapper.ExtMessageChannelMapper;
import io.github.atengk.solid.ext.message.model.MessageChannelPublicConfig;
import io.github.atengk.solid.ext.message.model.MessageChannelSecretConfig;
import io.github.atengk.solid.ext.message.support.MailChannelFoundationAdapter;
import io.github.atengk.solid.ext.message.support.MessageChannelCodec;
import io.github.atengk.solid.ext.message.support.MessageContextSupport;
import lombok.RequiredArgsConstructor;

/**
 * 基于数据库 {@code ext_message_channel} 按需加载的多租户动态邮件发信账号供给器。
 * <p>
 * 严格限定仅响应 {@code extmsg:t{tenantId}:{channelCode}} 逻辑命名空间，
 * 任何非本命名空间的账号名（如 {@code default} 与静态 YAML 账号）一律立即返回 {@code null}。
 * </p>
 *
 * @author Ateng
 * @since 2026-12-13
 */
@RequiredArgsConstructor
public class DynamicMailAccountProvider implements MailAccountProvider {

    private final ExtMessageChannelMapper channelMapper;
    private final MessageChannelCodec channelCodec;

    /**
     * 按规范逻辑账号名懒加载启用态 SMTP 发信账号配置与内存解密口令。
     *
     * @param accountName 逻辑账号名称
     * @return 邮件发信账号模型；命名不匹配、渠道不存在或已停用时返回 {@code null}
     */
    @Override
    public MailAccount loadAccount(String accountName) {
        MessageContextSupport.LogicalChannelKey key = MessageContextSupport.parseLogicalChannelName(accountName);
        if (key == null) {
            return null;
        }
        ExtMessageChannel entity = TenantContextHolder.runWithTenant(key.tenantId(), () ->
                channelMapper.selectOne(
                        new LambdaQueryWrapper<ExtMessageChannel>()
                                .eq(ExtMessageChannel::getTenantId, key.tenantId())
                                .eq(ExtMessageChannel::getChannelCode, key.channelCode())
                                .eq(ExtMessageChannel::getChannelType, MessageChannelType.EMAIL.name())
                                .eq(ExtMessageChannel::getStatus, 0)
                )
        );
        if (entity == null) {
            return null;
        }
        MessageChannelPublicConfig publicConfig = channelCodec.deserializePublicConfig(entity.getPublicConfigJson());
        MessageChannelSecretConfig secretConfig = channelCodec.deserializeSecretConfig(entity.getSecretConfigJson());
        return MailChannelFoundationAdapter.buildMailAccount(accountName.trim(), publicConfig, secretConfig);
    }
}
