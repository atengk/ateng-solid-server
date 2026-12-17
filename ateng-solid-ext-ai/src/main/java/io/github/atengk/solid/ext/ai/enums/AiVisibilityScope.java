package io.github.atengk.solid.ext.ai.enums;

/**
 * 知识库与企业助手租户内可见范围枚举（纯内部枚举，严禁实现 {@code IBaseEnum}）。
 *
 * @author Ateng
 * @since 2026-12-17
 */
public enum AiVisibilityScope {

    /**
     * 当前租户全员可见
     */
    ALL_TENANT,

    /**
     * 指定部门（含子部门）或指定角色成员可见
     */
    SPECIFIED_DEPT_ROLE,

    /**
     * 仅归属人个人私有可见
     */
    PRIVATE
}
