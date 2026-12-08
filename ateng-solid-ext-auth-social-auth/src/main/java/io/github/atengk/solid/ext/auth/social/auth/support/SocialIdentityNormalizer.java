package io.github.atengk.solid.ext.auth.social.auth.support;

import io.github.atengk.boot.core.exception.BusinessException;
import io.github.atengk.boot.social.model.SocialProviderType;
import io.github.atengk.boot.social.model.SocialUser;
import io.github.atengk.solid.ext.auth.social.api.result.ExtAuthSocialResultCode;
import io.github.atengk.solid.ext.auth.social.auth.model.NormalizedSocialIdentity;
import org.springframework.util.StringUtils;

import java.net.URI;
import java.util.Locale;

/**
 * 7 大社交平台外部身份归一器：将底座返回的 {@link SocialUser} 按平台协议稳定性收敛为
 * {@code (providerKey, externalScope, externalUserId)} 确定性三元组并清洗头像与展示快照。
 *
 * @author Ateng
 * @since 2026-12-08
 */
public class SocialIdentityNormalizer {

    private static final int MAX_PROVIDER_KEY_LENGTH = 64;
    private static final int MAX_SCOPE_LENGTH = 255;
    private static final int MAX_EXTERNAL_ID_LENGTH = 191;
    private static final int MAX_DISPLAY_NAME_LENGTH = 128;
    private static final int MAX_AVATAR_URL_LENGTH = 512;

    /**
     * 将底座换码所得 {@link SocialUser} 归一化为不可变外部身份三元组及安全展示快照。
     *
     * @param providerKey  本次授权渠道配置键（小写）
     * @param providerType 渠道声明或底座返回的社交平台协议类型
     * @param socialUser   底座返回的外部用户对象
     * @return 归一化外部身份值对象
     */
    public NormalizedSocialIdentity normalize(String providerKey, String providerType, SocialUser socialUser) {
        if (socialUser == null || !StringUtils.hasText(providerKey)) {
            throw new BusinessException(ExtAuthSocialResultCode.SOCIAL_EXCHANGE_FAILED, "第三方平台未返回有效身份信息");
        }
        String normalizedKey = trimToMax(providerKey.trim().toLowerCase(Locale.ROOT), MAX_PROVIDER_KEY_LENGTH);
        SocialProviderType resolvedType = resolveProviderType(
                StringUtils.hasText(providerType) ? providerType : socialUser.getProvider()
        );

        String rawScope = trimOrNull(socialUser.getTenantScopeId());
        String rawProviderUserId = trimOrNull(socialUser.getProviderUserId());
        String rawUnionId = trimOrNull(socialUser.getUnionId());
        String rawOpenId = trimOrNull(socialUser.getOpenId());

        String externalScope;
        String externalUserId;
        String externalUnionId;
        String externalOpenId;

        switch (resolvedType) {
            case WECOM -> {
                if (!StringUtils.hasText(rawScope)) {
                    throw new BusinessException(ExtAuthSocialResultCode.SOCIAL_EXCHANGE_FAILED, "企业微信未返回 corpid 作用域");
                }
                externalScope = rawScope;
                externalUserId = requireExternalId(rawProviderUserId, "企业微信未返回有效用户标识");
                externalUnionId = null;
                externalOpenId = rawOpenId;
            }
            case DINGTALK -> {
                // 钉钉 tenantScopeId 会随是否配置 corpId 波动，持久化作用域固定空串防断绑
                externalScope = "";
                externalUserId = requireExternalId(
                        firstNonBlank(rawProviderUserId, rawUnionId, rawOpenId),
                        "钉钉未返回有效用户标识"
                );
                externalUnionId = rawUnionId;
                externalOpenId = rawOpenId;
            }
            case FEISHU -> {
                externalScope = rawScope != null ? rawScope : "";
                externalUserId = requireExternalId(
                        firstNonBlank(rawProviderUserId, rawUnionId, rawOpenId),
                        "飞书未返回有效用户标识"
                );
                externalUnionId = rawUnionId;
                externalOpenId = rawOpenId;
            }
            case WECHAT_OPEN -> {
                // 微信开放平台优先取跨应用 unionid，无 unionid 时回退 openid
                externalScope = "";
                externalUserId = requireExternalId(
                        firstNonBlank(rawUnionId, rawProviderUserId, rawOpenId),
                        "微信开放平台未返回有效用户标识"
                );
                externalUnionId = rawUnionId;
                externalOpenId = firstNonBlank(rawOpenId, rawProviderUserId);
            }
            case GITHUB, GITEE -> {
                externalScope = "";
                externalUserId = requireExternalId(rawProviderUserId, resolvedType.getCode() + " 未返回有效数字主标识");
                externalUnionId = null;
                externalOpenId = firstNonBlank(rawOpenId, externalUserId);
            }
            case OIDC -> {
                if (!StringUtils.hasText(rawScope)) {
                    throw new BusinessException(ExtAuthSocialResultCode.SOCIAL_EXCHANGE_FAILED, "OIDC 身份令牌缺失签发方 iss");
                }
                externalScope = rawScope;
                externalUserId = requireExternalId(rawProviderUserId, "OIDC 身份令牌缺失主体标识 sub");
                externalUnionId = null;
                externalOpenId = firstNonBlank(rawOpenId, externalUserId);
            }
            default -> throw new BusinessException(ExtAuthSocialResultCode.SOCIAL_EXCHANGE_FAILED, "不支持的社交平台协议类型");
        }

        if (externalScope.length() > MAX_SCOPE_LENGTH || externalUserId.length() > MAX_EXTERNAL_ID_LENGTH) {
            throw new BusinessException(ExtAuthSocialResultCode.SOCIAL_EXCHANGE_FAILED, "第三方身份标识长度超出安全限制");
        }

        return new NormalizedSocialIdentity(
                normalizedKey,
                resolvedType.getCode(),
                externalScope,
                externalUserId,
                trimToMax(externalUnionId, MAX_EXTERNAL_ID_LENGTH),
                trimToMax(externalOpenId, MAX_EXTERNAL_ID_LENGTH),
                trimToMax(socialUser.getUsername(), MAX_DISPLAY_NAME_LENGTH),
                trimToMax(socialUser.getNickname(), MAX_DISPLAY_NAME_LENGTH),
                sanitizeAvatarUrl(socialUser.getAvatar())
        );
    }

    private static SocialProviderType resolveProviderType(String rawType) {
        if (!StringUtils.hasText(rawType)) {
            throw new BusinessException(ExtAuthSocialResultCode.SOCIAL_EXCHANGE_FAILED, "未识别的社交平台协议类型");
        }
        String normalized = SocialProviderType.normalize(rawType);
        for (SocialProviderType type : SocialProviderType.values()) {
            if (type.getCode().equalsIgnoreCase(normalized)) {
                return type;
            }
        }
        throw new BusinessException(ExtAuthSocialResultCode.SOCIAL_EXCHANGE_FAILED, "不支持的社交平台协议类型");
    }

    private static String requireExternalId(String value, String errorMessage) {
        if (!StringUtils.hasText(value)) {
            throw new BusinessException(ExtAuthSocialResultCode.SOCIAL_EXCHANGE_FAILED, errorMessage);
        }
        return value.trim();
    }

    /**
     * 过滤外部头像链接，仅放行 {@code http://} 与 {@code https://} 协议，拦截伪协议与存储型 XSS。
     *
     * @param rawAvatar 原始头像 URL
     * @return 安全头像链接或 {@code null}
     */
    public static String sanitizeAvatarUrl(String rawAvatar) {
        if (!StringUtils.hasText(rawAvatar)) {
            return null;
        }
        String trimmed = rawAvatar.trim();
        for (int i = 0; i < trimmed.length(); i++) {
            char ch = trimmed.charAt(i);
            if (ch == '\r' || ch == '\n' || ch < 0x20) {
                return null;
            }
        }
        try {
            URI uri = URI.create(trimmed);
            String scheme = uri.getScheme();
            String host = uri.getHost();
            if (scheme == null || host == null || host.isBlank()) {
                return null;
            }
            if (!"http".equalsIgnoreCase(scheme) && !"https".equalsIgnoreCase(scheme)) {
                return null;
            }
        } catch (IllegalArgumentException ex) {
            return null;
        }
        return trimmed.length() > MAX_AVATAR_URL_LENGTH ? trimmed.substring(0, MAX_AVATAR_URL_LENGTH) : trimmed;
    }

    private static String trimOrNull(String value) {
        return StringUtils.hasText(value) ? value.trim() : null;
    }

    private static String trimToMax(String value, int maxLength) {
        if (!StringUtils.hasText(value)) {
            return null;
        }
        String trimmed = value.trim();
        return trimmed.length() > maxLength ? trimmed.substring(0, maxLength) : trimmed;
    }

    private static String firstNonBlank(String... candidates) {
        if (candidates == null) {
            return null;
        }
        for (String candidate : candidates) {
            if (StringUtils.hasText(candidate)) {
                return candidate.trim();
            }
        }
        return null;
    }
}
