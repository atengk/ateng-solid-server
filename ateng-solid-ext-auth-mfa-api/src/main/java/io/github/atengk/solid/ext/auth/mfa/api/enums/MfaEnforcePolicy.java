package io.github.atengk.solid.ext.auth.mfa.api.enums;

import io.github.atengk.boot.core.enums.IBaseEnum;
import io.github.atengk.solid.common.constant.SolidConstants;
import lombok.AllArgsConstructor;
import lombok.Getter;

import java.util.Collection;

/**
 * 多因素认证（MFA）全局强制绑定策略枚举。
 *
 * @author Ateng
 * @since 2026-12-11
 */
@Getter
@AllArgsConstructor
public enum MfaEnforcePolicy implements IBaseEnum<String> {

    /**
     * 可选策略：由用户在个人中心自愿开启或解绑 MFA
     */
    OPTIONAL("OPTIONAL", "用户自愿开启"),

    /**
     * 仅强制超级管理员（{@code super_admin}）开启 MFA，其他账号自愿开启
     */
    SUPER_ADMIN_ONLY("SUPER_ADMIN_ONLY", "仅强制超级管理员"),

    /**
     * 全局全员强制开启 MFA（禁止自助解绑，未绑定用户须原地完成强制首绑）
     */
    ALL_USERS("ALL_USERS", "全员强制开启");

    /**
     * 策略编码
     */
    private final String code;

    /**
     * 策略展示名称
     */
    private final String label;

    /**
     * 判断给定角色编码集合在当前策略下是否受强制 MFA 约束。
     *
     * @param roleKeys 目标用户角色编码集合（可空）
     * @return 命中强制策略返回 {@code true}
     */
    public boolean isEnforcedForRoles(Collection<String> roleKeys) {
        if (this == ALL_USERS) {
            return true;
        }
        if (this == SUPER_ADMIN_ONLY) {
            return roleKeys != null && roleKeys.contains(SolidConstants.SUPER_ADMIN_ROLE);
        }
        return false;
    }
}
