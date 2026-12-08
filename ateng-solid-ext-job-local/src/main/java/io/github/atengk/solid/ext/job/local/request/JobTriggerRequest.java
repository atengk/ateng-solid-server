package io.github.atengk.solid.ext.job.local.request;

import lombok.Data;

/**
 * 定时任务异步手动触发请求体。
 *
 * @author Ateng
 * @since 2026-12-08
 */
@Data
public class JobTriggerRequest {

    /**
     * 可选运行时覆盖 JSON 参数（必须为空或合法顶层 JSON Object，自动剥离 traceId/userId/tenantId）
     */
    private String params;

    /**
     * 目标执行租户主键（仅 DYNAMIC + JobTenantMode.PARAM 且启用多租户时生效并校检可用性）
     */
    private Long targetTenantId;
}
