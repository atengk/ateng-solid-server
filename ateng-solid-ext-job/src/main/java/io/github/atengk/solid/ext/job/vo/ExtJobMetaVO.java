package io.github.atengk.solid.ext.job.vo;

import java.util.List;

/**
 * 分布式任务调度中心前端嵌入挂载元数据与本节点执行器状态摘要响应视图（{@code GET /admin/ext/job/meta}）。
 *
 * @param mode                调度中心运行模式（{@code embedded} 内嵌 / {@code remote} 外接独立服务端）
 * @param consoleUrl          同源受权控制台入口路径（固定 {@code /admin/ext/job/console/ateng-job/}）
 * @param authHeaderName      前端免登桥接发送的认证请求头名（默认 {@code satoken-admin}）
 * @param authHeaderPrefix    前端免登桥接认证值前缀（默认空串）
 * @param tenantHeaderName    前端免登桥接发送的独立调度租户头名（默认 {@code X-Ateng-Job-Tenant}）
 * @param multiTenantEnabled  当前宿主是否开启行级多租户模式
 * @param initialTenantScope  进入调度中心时的初始调度租户域（单租户为 {@code default}，多租户为归属或当前工作租户）
 * @param canSwitchTenant     当前主体是否允许在控制台中跨租户/全局域切换
 * @param workerEnabled       本业务节点是否启用了执行器角色
 * @param workerGroup         本业务节点注册的工作组名称
 * @param workerRunning       本业务节点引擎或远程执行器生命周期是否处于运行态
 * @param workerAuthMode      机器鉴权模式名称（内嵌为 {@code EMBEDDED}，外接为脱敏枚举名，绝不下发任何密钥）
 * @param upstreamConfigured  控制台通道是否已就绪（内嵌模式恒为 {@code true}，外接模式取决于是否配置上游地址）
 * @param grantedPermissions  当前操作人获准的宿主 {@code ext:job:*} 权限清单
 * @param allowedWorkerGroups 当前操作人允许观测的工作组白名单（空集合表示不限制）
 * @author Ateng
 * @since 2027-01-01
 */
public record ExtJobMetaVO(
        String mode,
        String consoleUrl,
        String authHeaderName,
        String authHeaderPrefix,
        String tenantHeaderName,
        boolean multiTenantEnabled,
        String initialTenantScope,
        boolean canSwitchTenant,
        boolean workerEnabled,
        String workerGroup,
        boolean workerRunning,
        String workerAuthMode,
        boolean upstreamConfigured,
        List<String> grantedPermissions,
        List<String> allowedWorkerGroups
) {
}
