package io.github.atengk.solid.ext.auth.social.auth.model;

/**
 * 经平台规则归一与安全清洗后的第三方外部身份值对象（严禁携带 OAuth 令牌、原始属性与联系隐私字段）。
 *
 * @param providerKey      社交渠道配置键（小写，如 github、wecom-main）
 * @param providerType     社交平台协议类型（大写枚举名）
 * @param externalScope    归一化外部作用域（无作用域平台固定空串 {@code ""}）
 * @param externalUserId   归一化不可变外部用户主标识
 * @param externalUnionId  原始跨应用联合标识（可空）
 * @param externalOpenId   原始应用级开放标识（可空）
 * @param externalUsername 外部登录名展示快照（可空，已截断）
 * @param externalNickname 外部昵称展示快照（可空，已截断）
 * @param externalAvatar   外部头像安全链接快照（仅限 http/https，可空）
 * @author Ateng
 * @since 2026-12-08
 */
public record NormalizedSocialIdentity(
        String providerKey,
        String providerType,
        String externalScope,
        String externalUserId,
        String externalUnionId,
        String externalOpenId,
        String externalUsername,
        String externalNickname,
        String externalAvatar
) {
}
