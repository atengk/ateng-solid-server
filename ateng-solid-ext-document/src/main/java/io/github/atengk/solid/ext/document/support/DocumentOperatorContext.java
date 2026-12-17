package io.github.atengk.solid.ext.document.support;

import java.io.Serial;
import java.io.Serializable;

/**
 * 控制器解析并传入服务层的文档中心操作人身份与工作租户上下文（零 Web/Servlet 耦合）。
 *
 * @param workTenantId  当前操作生效的工作租户主键（超管观察态切换后为目标租户，否则同归属租户）
 * @param ownerTenantId 登录用户自身归属租户主键
 * @param userId        当前登录用户主键
 * @param username      当前登录账号名称快照
 * @param superAdmin    是否平台超级管理员角色
 * @author Ateng
 * @since 2026-12-17
 */
public record DocumentOperatorContext(
        Long workTenantId,
        Long ownerTenantId,
        Long userId,
        String username,
        boolean superAdmin
) implements Serializable {

    @Serial
    private static final long serialVersionUID = 1L;
}
