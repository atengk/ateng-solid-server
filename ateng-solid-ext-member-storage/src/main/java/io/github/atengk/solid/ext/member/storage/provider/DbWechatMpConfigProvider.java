package io.github.atengk.solid.ext.member.storage.provider;

import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import io.github.atengk.boot.core.context.TenantContextHolder;
import io.github.atengk.boot.core.util.JsonUtil;
import io.github.atengk.boot.wechat.mp.model.WechatMpAppConfig;
import io.github.atengk.boot.wechat.mp.spi.WechatMpConfigProvider;
import io.github.atengk.solid.common.enums.CommonStatusEnum;
import io.github.atengk.solid.ext.member.storage.entity.ExtMemberClient;
import io.github.atengk.solid.ext.member.storage.mapper.ExtMemberClientMapper;
import io.github.atengk.solid.ext.member.storage.model.MemberClientSecretConfig;
import io.github.atengk.solid.ext.member.storage.support.MemberCryptoSupport;
import lombok.RequiredArgsConstructor;
import org.springframework.util.StringUtils;

import java.util.Optional;

/**
 * 基于数据库加密托管的微信小程序动态配置供给器（实现底座 {@link WechatMpConfigProvider}）。
 * <p>
 * 仅解析规范逻辑应用键 {@code extmember_t{tenantId}_{appId}}，并只加载 {@code channel_type = 'WECHAT_MP'}
 * 且未逻辑删除的终端应用配置；停用应用仍返回 {@code enabled = false} 对象以使底座精确返回 {@code APP_DISABLED}。
 * </p>
 *
 * @author Ateng
 * @since 2026-12-24
 */
@RequiredArgsConstructor
public class DbWechatMpConfigProvider implements WechatMpConfigProvider {

    private final ExtMemberClientMapper clientMapper;

    @Override
    public Optional<WechatMpAppConfig> findByKey(String appKey) {
        Optional<MemberCryptoSupport.ParsedAppKey> parsed = MemberCryptoSupport.parseLogicalAppKey(appKey);
        if (parsed.isEmpty()) {
            return Optional.empty();
        }
        MemberCryptoSupport.ParsedAppKey key = parsed.get();
        ExtMemberClient entity = TenantContextHolder.runWithTenant(key.tenantId(), () -> clientMapper.selectOne(
                Wrappers.<ExtMemberClient>lambdaQuery()
                        .eq(ExtMemberClient::getTenantId, key.tenantId())
                        .eq(ExtMemberClient::getChannelType, MemberCryptoSupport.CHANNEL_WECHAT_MP)
                        .eq(ExtMemberClient::getAppId, key.appId())
                        .last("LIMIT 1")
        ));
        return toWechatConfig(entity);
    }

    @Override
    public Optional<WechatMpAppConfig> findByAppId(String appId) {
        if (!StringUtils.hasText(appId)) {
            return Optional.empty();
        }
        String normalizedAppId = appId.trim();
        ExtMemberClient entity = TenantContextHolder.runWithoutTenant(() -> clientMapper.selectOne(
                Wrappers.<ExtMemberClient>lambdaQuery()
                        .eq(ExtMemberClient::getChannelType, MemberCryptoSupport.CHANNEL_WECHAT_MP)
                        .eq(ExtMemberClient::getAppId, normalizedAppId)
                        .last("LIMIT 1")
        ));
        return toWechatConfig(entity);
    }

    private static Optional<WechatMpAppConfig> toWechatConfig(ExtMemberClient entity) {
        if (entity == null || !StringUtils.hasText(entity.getAppId())) {
            return Optional.empty();
        }
        MemberClientSecretConfig secret = StringUtils.hasText(entity.getSecretConfigJson())
                ? JsonUtil.parseObject(entity.getSecretConfigJson(), MemberClientSecretConfig.class)
                : null;
        if (secret == null || !StringUtils.hasText(secret.getAppSecret())) {
            return Optional.empty();
        }
        String logicalKey = MemberCryptoSupport.buildLogicalAppKey(entity.getTenantId(), entity.getAppId());
        boolean enabled = CommonStatusEnum.NORMAL.getCode().equals(entity.getStatus());
        return Optional.of(WechatMpAppConfig.of(logicalKey, entity.getAppId().trim(), secret.getAppSecret().trim(), enabled));
    }
}
