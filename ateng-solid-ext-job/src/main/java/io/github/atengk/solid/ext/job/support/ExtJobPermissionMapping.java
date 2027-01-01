package io.github.atengk.solid.ext.job.support;

import java.util.List;

/**
 * 宿主菜单按钮权限码（{@code ext:job:*}）与外置调度中心控制面六项权限原子（{@code ateng-job:*}）1:1 映射定义。
 *
 * @author Ateng
 * @since 2027-01-01
 */
public enum ExtJobPermissionMapping {

    /**
     * 只读查询任务定义、执行记录、工作流、排除日历与节点列表
     */
    READ("ext:job:read", "ateng-job:read", false),

    /**
     * 查看执行日志与订阅实时 SSE 日志流
     */
    LOG_READ("ext:job:log:read", "ateng-job:log:read", false),

    /**
     * 新增、编辑、启停、回滚任务定义、工作流与排除日历
     */
    DEFINITION_WRITE("ext:job:definition:write", "ateng-job:definition:write", false),

    /**
     * 手动触发、重跑与动态切片续跑
     */
    EXECUTION_TRIGGER("ext:job:execution:trigger", "ateng-job:execution:trigger", false),

    /**
     * 取消执行中的任务、工作流或按业务键批量中止
     */
    EXECUTION_CANCEL("ext:job:execution:cancel", "ateng-job:execution:cancel", false),

    /**
     * 跨租户域切换与平台全局域治理（仅限平台默认租户 {@code 0} 主体持有）
     */
    TENANT_ADMIN("ext:job:tenant:admin", "ateng-job:tenant:admin", true);

    /**
     * 全部映射项只读视图
     */
    public static final List<ExtJobPermissionMapping> ALL = List.of(values());

    /**
     * 宿主 RBAC 菜单按钮权限码
     */
    private final String solidCode;

    /**
     * 上游 {@code ateng-job} 控制面权限原子编码
     */
    private final String upstreamCode;

    /**
     * 是否仅限平台默认租户（{@code ownerTenantId == 0}）授予
     */
    private final boolean platformOnly;

    ExtJobPermissionMapping(String solidCode, String upstreamCode, boolean platformOnly) {
        this.solidCode = solidCode;
        this.upstreamCode = upstreamCode;
        this.platformOnly = platformOnly;
    }

    public String getSolidCode() {
        return solidCode;
    }

    public String getUpstreamCode() {
        return upstreamCode;
    }

    public boolean isPlatformOnly() {
        return platformOnly;
    }
}
