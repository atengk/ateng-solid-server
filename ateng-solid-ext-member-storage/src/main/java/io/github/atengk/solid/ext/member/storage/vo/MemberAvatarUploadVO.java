package io.github.atengk.solid.ext.member.storage.vo;

/**
 * C 端会员头像上传结果视图。
 *
 * @param avatarKey 持久化的相对对象键
 * @param avatarUrl 动态签发的 2 小时 {@code inline} 预签名直链
 * @author Ateng
 * @since 2026-12-24
 */
public record MemberAvatarUploadVO(String avatarKey, String avatarUrl) {
}
