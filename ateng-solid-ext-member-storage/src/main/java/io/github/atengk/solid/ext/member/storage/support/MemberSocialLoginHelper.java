package io.github.atengk.solid.ext.member.storage.support;

import io.github.atengk.boot.core.exception.BusinessException;
import io.github.atengk.boot.social.exception.SocialException;
import io.github.atengk.boot.social.model.SocialCallback;
import io.github.atengk.boot.social.model.SocialExchangeResult;
import io.github.atengk.boot.social.model.SocialUser;
import io.github.atengk.boot.social.template.SocialAuthTemplate;
import io.github.atengk.solid.ext.member.api.result.ExtMemberResultCode;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.util.StringUtils;

import java.net.URI;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * 微信开放平台 App 与 Sign in with Apple 原生凭证直换协作者（经由 {@code ateng-boot-social} 零密钥出境调用）。
 * <p>
 * 仅记录逻辑应用键与异常类型，严禁输出授权码、身份令牌、nonce、私钥或刷新令牌；
 * 所有底层社交异常均转为无 cause 的纯 {@link BusinessException} 以兼容 Dubbo 序列化边界。
 * </p>
 *
 * @author Ateng
 * @since 2026-12-28
 */
@Slf4j
@RequiredArgsConstructor
public class MemberSocialLoginHelper {

    /**
     * 首登社交昵称最大保留长度
     */
    public static final int MAX_NICKNAME_LENGTH = 64;

    /**
     * 首登外部 HTTPS 头像链接最大长度
     */
    public static final int MAX_AVATAR_URL_LENGTH = 512;

    private static final String EXTRA_IDENTITY_TOKEN = "identityToken";
    private static final String EXTRA_RAW_NONCE = "rawNonce";
    private static final String EXTRA_NONCE = "nonce";

    private final ObjectProvider<SocialAuthTemplate> socialAuthTemplateProvider;

    /**
     * 使用微信 App 一次性授权码调用 {@code WechatOpenOAuthProvider#directExchangeUser} 换取用户身份与资料。
     *
     * @param logicalKey 隔离逻辑应用键（{@code extmember_social_t{tenantId}_WECHAT_APP_{appId}}）
     * @param code       微信 SDK 返回的一次性授权码
     * @return 校验非空 {@code openId/providerUserId} 后的社交用户对象
     */
    public SocialUser exchangeWechatAppUser(String logicalKey, String code) {
        if (!StringUtils.hasText(code)) {
            throw new BusinessException(ExtMemberResultCode.WECHAT_APP_LOGIN_FAILED);
        }
        SocialAuthTemplate template = socialAuthTemplateProvider != null
                ? socialAuthTemplateProvider.getIfAvailable()
                : null;
        if (template == null) {
            throw new BusinessException(ExtMemberResultCode.WECHAT_APP_LOGIN_FAILED, "微信开放平台社交登录组件未装配");
        }
        SocialCallback callback = SocialCallback.builder()
                .code(code.trim())
                .build();
        SocialExchangeResult result;
        try {
            result = template.directExchangeUser(logicalKey, callback);
        } catch (SocialException | IllegalArgumentException ex) {
            log.warn("微信 App 原生登录换码失败: logicalKey={}, errorType={}", logicalKey, ex.getClass().getSimpleName());
            throw new BusinessException(ExtMemberResultCode.WECHAT_APP_LOGIN_FAILED);
        }
        SocialUser user = result != null ? result.getSocialUser() : null;
        if (user == null || !StringUtils.hasText(firstNonBlank(user.getOpenId(), user.getProviderUserId()))) {
            throw new BusinessException(ExtMemberResultCode.WECHAT_APP_LOGIN_FAILED);
        }
        return user;
    }

    /**
     * 校验 Sign in with Apple 原生 {@code identityToken} 并在携带授权码且配置完整 {@code .p8} 时换取 {@code refresh_token}。
     *
     * @param logicalKey        隔离逻辑应用键（{@code extmember_social_t{tenantId}_APPLE_{appId}}）
     * @param identityToken     Apple 原生 RS256 身份令牌 JWT
     * @param authorizationCode 可选一次性授权码
     * @param rawNonce          可选原始 nonce（底座负责 SHA-256 摘要校验）
     * @param nonce             可选声明 nonce
     * @return 校验非空 {@code sub} 后的社交用户对象
     */
    public SocialUser exchangeAppleUser(
            String logicalKey,
            String identityToken,
            String authorizationCode,
            String rawNonce,
            String nonce
    ) {
        if (!StringUtils.hasText(identityToken)) {
            throw new BusinessException(ExtMemberResultCode.APPLE_LOGIN_FAILED);
        }
        SocialAuthTemplate template = socialAuthTemplateProvider != null
                ? socialAuthTemplateProvider.getIfAvailable()
                : null;
        if (template == null) {
            throw new BusinessException(ExtMemberResultCode.APPLE_LOGIN_FAILED, "Sign in with Apple 社交登录组件未装配");
        }
        Map<String, String> extraParams = new LinkedHashMap<>();
        extraParams.put(EXTRA_IDENTITY_TOKEN, identityToken.trim());
        String trimmedRawNonce = trimToNull(rawNonce);
        if (trimmedRawNonce != null) {
            extraParams.put(EXTRA_RAW_NONCE, trimmedRawNonce);
        }
        String trimmedNonce = trimToNull(nonce);
        if (trimmedNonce != null) {
            extraParams.put(EXTRA_NONCE, trimmedNonce);
        }
        SocialCallback callback = SocialCallback.builder()
                .code(trimToNull(authorizationCode))
                .extraParams(extraParams)
                .build();
        SocialExchangeResult result;
        try {
            result = template.directExchangeUser(logicalKey, callback);
        } catch (SocialException | IllegalArgumentException ex) {
            log.warn("Apple 原生登录验签换取失败: logicalKey={}, errorType={}", logicalKey, ex.getClass().getSimpleName());
            throw new BusinessException(ExtMemberResultCode.APPLE_LOGIN_FAILED);
        }
        SocialUser user = result != null ? result.getSocialUser() : null;
        if (user == null || !StringUtils.hasText(firstNonBlank(user.getOpenId(), user.getProviderUserId()))) {
            throw new BusinessException(ExtMemberResultCode.APPLE_LOGIN_FAILED);
        }
        return user;
    }

    /**
     * 尽力吊销 Apple 刷新令牌（失败仅记录脱敏 WARN 日志，绝不抛错阻塞解绑或账号注销闭环）。
     *
     * @param logicalKey  Apple 隔离逻辑应用键（{@code extmember_social_t{clientTenantId}_APPLE_{appId}}）
     * @param revokeToken 解密后的 Apple {@code refresh_token}
     */
    public void revokeAppleTokenBestEffort(String logicalKey, String revokeToken) {
        String trimmedKey = trimToNull(logicalKey);
        String trimmedToken = trimToNull(revokeToken);
        if (trimmedKey == null || trimmedToken == null) {
            return;
        }
        SocialAuthTemplate template = socialAuthTemplateProvider != null
                ? socialAuthTemplateProvider.getIfAvailable()
                : null;
        if (template == null) {
            log.warn("Apple 令牌吊销跳过：SocialAuthTemplate 未装配, logicalKey={}", trimmedKey);
            return;
        }
        try {
            template.revokeToken(trimmedKey, trimmedToken);
        } catch (RuntimeException ex) {
            log.warn("Apple 令牌吊销失败（已降级忽略，不回滚解绑/注销）: logicalKey={}, errorType={}",
                    trimmedKey, ex.getClass().getSimpleName());
        }
    }

    /**
     * 清洗首登社交昵称：空值使用兜底文案，超长按 64 字符裁剪。
     *
     * @param rawNickname 原始昵称
     * @param fallback    空值兜底昵称
     * @return 清洗后的昵称
     */
    public static String sanitizeNickname(String rawNickname, String fallback) {
        String trimmed = trimToNull(rawNickname);
        if (trimmed == null) {
            return fallback;
        }
        return trimmed.length() <= MAX_NICKNAME_LENGTH ? trimmed : trimmed.substring(0, MAX_NICKNAME_LENGTH);
    }

    /**
     * 清洗首登外部头像地址：仅接受合法 {@code https://} 且长度不超过 512 的绝对直链。
     *
     * @param rawUrl 原始头像地址
     * @return 合法 HTTPS 直链；不合规时返回 {@code null}
     */
    public static String sanitizeExternalHttpsAvatarUrl(String rawUrl) {
        String trimmed = trimToNull(rawUrl);
        if (trimmed == null || trimmed.length() > MAX_AVATAR_URL_LENGTH) {
            return null;
        }
        try {
            URI uri = URI.create(trimmed);
            if ("https".equalsIgnoreCase(uri.getScheme()) && StringUtils.hasText(uri.getHost())) {
                return trimmed;
            }
            return null;
        } catch (IllegalArgumentException ex) {
            return null;
        }
    }

    /**
     * 返回首个非空白文本。
     *
     * @param primary  优先值
     * @param fallback 备选值
     * @return 去除首尾空白后的结果，均为空白返回 {@code null}
     */
    public static String firstNonBlank(String primary, String fallback) {
        String p = trimToNull(primary);
        return p != null ? p : trimToNull(fallback);
    }

    private static String trimToNull(String value) {
        if (!StringUtils.hasText(value)) {
            return null;
        }
        String trimmed = value.trim();
        return trimmed.isEmpty() ? null : trimmed;
    }
}
