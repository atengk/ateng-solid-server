package io.github.atengk.solid.ext.job.enums;

import io.github.atengk.boot.core.code.IResultCode;
import lombok.AllArgsConstructor;
import lombok.Getter;

/**
 * 分布式任务调度扩展模块（{@code ext-job}）业务错误码枚举（专属分段：{@code 132001 ~ 132999}）。
 *
 * @author Ateng
 * @since 2027-01-01
 */
@Getter
@AllArgsConstructor
public enum ExtJobResultCode implements IResultCode {

    /**
     * 未配置外置任务调度中心（{@code ateng-job-server}）访问地址
     */
    UPSTREAM_NOT_CONFIGURED(132001, "未配置外置任务调度中心服务地址"),

    /**
     * 外置任务调度中心网络不可达或连接失败
     */
    UPSTREAM_UNAVAILABLE(132002, "外置任务调度中心暂不可用，请稍后重试"),

    /**
     * 代理转发至外置任务调度中心超时
     */
    UPSTREAM_TIMEOUT(132003, "访问外置任务调度中心超时"),

    /**
     * 请求路径包含越界穿越、非法编码或不在允许代理边界内
     */
    INVALID_PROXY_PATH(132004, "非法的调度控制台代理路径"),

    /**
     * 当前业务租户有效套餐未包含 {@code job} 扩展授权
     */
    TENANT_PACKAGE_NOT_GRANTED(132005, "当前租户未开通任务调度中心扩展权限"),

    /**
     * 试图跨租户访问非归属调度域或未持有平台跨租户管理权
     */
    TENANT_SCOPE_FORBIDDEN(132006, "无权访问目标调度租户域"),

    /**
     * 平台管理员尝试切换至不存在、已停用或已过期的目标租户
     */
    TARGET_TENANT_UNAVAILABLE(132007, "目标调度租户不存在、已停用或已过期"),

    /**
     * 当前登录主体缺少任一 {@code ext:job:*} 调度操作权限
     */
    PERMISSION_DENIED(132008, "缺少访问任务调度中心的必要操作权限"),

    /**
     * 调度控制台静态资源入口收到非 {@code GET}/{@code HEAD} 请求
     */
    METHOD_NOT_ALLOWED(132009, "调度控制台静态资源仅支持只读请求"),

    /**
     * 代理目标地址或请求头配置不合法
     */
    PROXY_CONFIG_INVALID(132010, "任务调度控制台代理配置不合法");

    /**
     * 6 位唯一业务状态码
     */
    private final Integer code;

    /**
     * 默认中文错误提示
     */
    private final String msg;
}
