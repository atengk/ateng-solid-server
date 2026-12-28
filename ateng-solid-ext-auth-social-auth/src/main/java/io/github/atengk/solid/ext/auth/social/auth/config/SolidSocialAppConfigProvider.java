package io.github.atengk.solid.ext.auth.social.auth.config;

import io.github.atengk.boot.social.config.SocialAppConfig;
import io.github.atengk.boot.social.spi.SocialAppConfigProvider;
import io.github.atengk.solid.common.constant.SolidConstants;
import io.github.atengk.solid.ext.auth.social.auth.properties.SolidExtAuthSocialProperties;
import lombok.RequiredArgsConstructor;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.util.CollectionUtils;
import org.springframework.util.StringUtils;

import java.util.List;
import java.util.Map;

/**
 * 社交渠道配置单源桥接器：仅从 {@code ateng.solid.ext.auth-social.providers.*} 筛选已启用渠道组装
 * {@link SocialAppConfig}，并强制锁定管理端会话域 {@code admin} 与禁止自动建号不变量。
 *
 * @author Ateng
 * @since 2026-12-08
 */
@Order(Ordered.LOWEST_PRECEDENCE - 200)
@RequiredArgsConstructor
public class SolidSocialAppConfigProvider implements SocialAppConfigProvider, Ordered {

    private static final int ORDER = Ordered.LOWEST_PRECEDENCE - 200;

    private final SolidExtAuthSocialProperties socialProperties;

    @Override
    public int getOrder() {
        return ORDER;
    }

    @Override
    public SocialAppConfig getAppConfig(String appKey) {
        SolidExtAuthSocialProperties.ProviderItem item = socialProperties.findEnabledProvider(appKey);
        if (item == null) {
            return null;
        }
        String normalizedAppKey = appKey.trim().toLowerCase(java.util.Locale.ROOT);
        List<String> scopes = CollectionUtils.isEmpty(item.getScopes())
                ? null
                : List.copyOf(item.getScopes());
        Map<String, String> extra = CollectionUtils.isEmpty(item.getExtra())
                ? null
                : Map.copyOf(item.getExtra());

        return SocialAppConfig.builder()
                .appKey(normalizedAppKey)
                .provider(StringUtils.hasText(item.getProvider()) ? item.resolveNormalizedProviderType() : null)
                .clientId(trimToNull(item.getClientId()))
                .clientSecret(trimToNull(item.getClientSecret()))
                .redirectUri(item.getRedirectUri() != null ? item.getRedirectUri().trim() : "")
                .scopes(scopes)
                .pkce(item.getPkce())
                .ignoreCheckState(item.isIgnoreCheckState())
                .loginType(SolidConstants.ADMIN_LOGIN_TYPE)
                .autoSignUp(false)
                .rejectSnapshotUser(socialProperties.resolveEffectiveRejectSnapshotUser(item))
                .proxy(item.getProxy())
                .connectTimeout(item.getConnectTimeout())
                .readTimeout(item.getReadTimeout())
                .wecom(item.getWecom())
                .dingtalk(item.getDingtalk())
                .github(item.getGithub())
                .gitee(item.getGitee())
                .oidc(item.getOidc())
                .extra(extra)
                .build();
    }

    private static String trimToNull(String value) {
        return StringUtils.hasText(value) ? value.trim() : null;
    }
}
