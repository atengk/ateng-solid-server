package io.github.atengk.solid.ext.document.enums;

/**
 * 视觉印章作用域枚举（严格区分租户公章与个人隐私签名章，不实现 {@code IBaseEnum}）。
 *
 * @author Ateng
 * @since 2026-12-17
 */
public enum DocumentSealScope {

    /**
     * 租户企业公章（{@code owner_user_id = 0}，由公章管理员维护，本租户成员可用）
     */
    TENANT_PUBLIC,

    /**
     * 个人签名章（{@code owner_user_id = currentUserId}，严格仅本人查看与使用）
     */
    PERSONAL
}
