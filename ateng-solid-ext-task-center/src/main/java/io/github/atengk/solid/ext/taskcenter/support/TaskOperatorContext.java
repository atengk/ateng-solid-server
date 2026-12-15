package io.github.atengk.solid.ext.taskcenter.support;

/**
 * 控制器解析后的标准化操作人及工作租户身份上下文（隔离 Service 层与 Web 会话 API）。
 *
 * @param effectiveTenantId 当前生效工作租户主键
 * @param ownerTenantId     登录账号自身归属租户主键
 * @param userId            登录用户主键
 * @param username          登录用户账号快照
 * @param superAdmin        是否平台超级管理员
 * @author Ateng
 * @since 2026-12-15
 */
public record TaskOperatorContext(
        Long effectiveTenantId,
        Long ownerTenantId,
        Long userId,
        String username,
        boolean superAdmin
) {
}
