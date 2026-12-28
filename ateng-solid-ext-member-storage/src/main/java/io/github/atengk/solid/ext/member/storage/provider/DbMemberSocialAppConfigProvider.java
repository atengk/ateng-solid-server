package io.github.atengk.solid.ext.member.storage.provider;

import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import io.github.atengk.boot.core.context.TenantContextHolder;
import io.github.atengk.boot.core.util.JsonUtil;
import io.github.atengk.boot.social.config.AppleAppConfig;
import io.github.atengk.boot.social.config.SocialAppConfig;
import io.github.atengk.boot.social.model.SocialProviderType;
import io.github.atengk.boot.social.spi.SocialAppConfigProvider;
import io.github.atengk.solid.common.constant.SolidConstants;
import io.github.atengk.solid.common.enums.CommonStatusEnum;
import io.github.atengk.solid.ext.member.api.properties.SolidExtMemberProperties;
import io.github.atengk.solid.ext.member.storage.entity.ExtMemberClient;
import io.github.atengk.solid.ext.member.storage.mapper.ExtMemberClientMapper;
import io.github.atengk.solid.ext.member.storage.model.MemberClientPublicConfig;
import io.github.atengk.solid.ext.member.storage.model.MemberClientSecretConfig;
import io.github.atengk.solid.ext.member.storage.support.MemberCryptoSupport;
import lombok.RequiredArgsConstructor;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.util.StringUtils;

import java.util.Optional;

/**
 * 基于数据库加密托管的 C 端社交终端（{@code WECHAT_APP} / {@code APPLE}）链式动态配置供给器。
 * <p>
 * 仅响应专属命名空间前缀 {@code extmember_social_t{tenantId}_{channelType}_{appId}}，
 * 未匹配前缀、记录不存在或应用停用时统一返回 {@code null} 以交由链条下一供给器处理，
 * 与 B 端 {@code SolidSocialAppConfigProvider} 完全隔离共存。
 * </p>
 *
 * @author Ateng
 * @since 2026-12-28
 */
@Order(Ordered.LOWEST_PRECEDENCE - 100)
@RequiredArgsConstructor
public class DbMemberSocialAppConfigProvider implements SocialAppConfigProvider, Ordered {

    /**
     * 链式供给器优先级（晚于 B 端 {@code SolidSocialAppConfigProvider}）
     */
    public static final int ORDER = Ordered.LOWEST_PRECEDENCE - 100;

    private final ExtMemberClientMapper clientMapper;
    private final SolidExtMemberProperties properties;

    @Override
    public int getOrder() {
        return ORDER;
    }

    @Override
    public SocialAppConfig getAppConfig(String appKey) {
        Optional<MemberCryptoSupport.ParsedSocialAppKey> parsed = MemberCryptoSupport.parseSocialLogicalAppKey(appKey);
        if (parsed.isEmpty()) {
            return null;
        }
        MemberCryptoSupport.ParsedSocialAppKey key = parsed.get();
        ExtMemberClient entity = TenantContextHolder.runWithTenant(key.tenantId(), () -> clientMapper.selectOne(
                Wrappers.<ExtMemberClient>lambdaQuery()
                        .eq(ExtMemberClient::getTenantId, key.tenantId())
                        .eq(ExtMemberClient::getChannelType, key.channelType())
                        .eq(ExtMemberClient::getAppId, key.appId())
                        .eq(ExtMemberClient::getStatus, CommonStatusEnum.NORMAL.getCode())
                        .last("LIMIT 1")
        ));
        if (entity == null || !StringUtils.hasText(entity.getAppId())) {
            return null;
        }
        if (MemberCryptoSupport.CHANNEL_WECHAT_APP.equals(key.channelType())) {
            return toWechatAppConfig(appKey.trim(), entity);
        }
        if (MemberCryptoSupport.CHANNEL_APPLE.equals(key.channelType())) {
            return toAppleAppConfig(appKey.trim(), entity);
        }
        return null;
    }

    private static SocialAppConfig toWechatAppConfig(String logicalKey, ExtMemberClient entity) {
        MemberClientSecretConfig secret = parseSecret(entity.getSecretConfigJson());
        if (secret == null || !StringUtils.hasText(secret.getAppSecret())) {
            return null;
        }
        return SocialAppConfig.builder()
                .appKey(logicalKey)
                .provider(SocialProviderType.WECHAT_OPEN.getCode())
                .clientId(entity.getAppId().trim())
                .clientSecret(secret.getAppSecret().trim())
                .loginType(SolidConstants.APP_LOGIN_TYPE)
                .autoSignUp(false)
                .build();
    }

    private SocialAppConfig toAppleAppConfig(String logicalKey, ExtMemberClient entity) {
        MemberClientPublicConfig publicConfig = parsePublic(entity.getPublicConfigJson());
        MemberClientSecretConfig secretConfig = parseSecret(entity.getSecretConfigJson());
        AppleAppConfig.AppleAppConfigBuilder appleBuilder = AppleAppConfig.builder();

        String teamId = publicConfig != null ? trimToNull(publicConfig.getAppleTeamId()) : null;
        String keyId = publicConfig != null ? trimToNull(publicConfig.getAppleKeyId()) : null;
        String privateKeyPem = secretConfig != null ? trimToNull(secretConfig.getApplePrivateKeyPem()) : null;
        if (teamId != null && keyId != null && privateKeyPem != null) {
            appleBuilder.teamId(teamId).keyId(keyId).privateKeyPem(privateKeyPem);
        }

        // 仅在非生产联调/E2E 场景由属性驱动端点覆写（prod 下由 ExtMemberStorageProdFailFastGuard 强制熔断）
        SolidExtMemberProperties.Apple appleProps = properties != null ? properties.getApple() : null;
        if (appleProps != null) {
            if (StringUtils.hasText(appleProps.getIssuerUri())) {
                appleBuilder.issuerUri(appleProps.getIssuerUri().trim());
            }
            if (StringUtils.hasText(appleProps.getJwksUri())) {
                appleBuilder.jwksUri(appleProps.getJwksUri().trim());
            }
            if (StringUtils.hasText(appleProps.getTokenUri())) {
                appleBuilder.tokenUri(appleProps.getTokenUri().trim());
            }
            if (StringUtils.hasText(appleProps.getRevocationUri())) {
                appleBuilder.revocationUri(appleProps.getRevocationUri().trim());
            }
            if (appleProps.isAllowInsecureHttp()) {
                appleBuilder.allowInsecureHttp(true);
            }
        }

        return SocialAppConfig.builder()
                .appKey(logicalKey)
                .provider(SocialProviderType.APPLE.getCode())
                .clientId(entity.getAppId().trim())
                .loginType(SolidConstants.APP_LOGIN_TYPE)
                .autoSignUp(false)
                .apple(appleBuilder.build())
                .build();
    }

    private static MemberClientPublicConfig parsePublic(String json) {
        if (!StringUtils.hasText(json)) {
            return null;
        }
        return JsonUtil.parseObject(json, MemberClientPublicConfig.class);
    }

    private static MemberClientSecretConfig parseSecret(String json) {
        if (!StringUtils.hasText(json)) {
            return null;
        }
        return JsonUtil.parseObject(json, MemberClientSecretConfig.class);
    }

    private static String trimToNull(String value) {
        if (!StringUtils.hasText(value)) {
            return null;
        }
        String trimmed = value.trim();
        return trimmed.isEmpty() ? null : trimmed;
    }
}
