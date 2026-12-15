package io.github.atengk.solid.ext.workflow.controller;

import cn.dev33.satoken.annotation.SaCheckLogin;
import cn.dev33.satoken.annotation.SaCheckPermission;
import io.github.atengk.boot.core.audit.OperateTypeEnum;
import io.github.atengk.boot.core.model.PageResult;
import io.github.atengk.boot.core.model.Result;
import io.github.atengk.boot.web.annotation.OperateLog;
import io.github.atengk.solid.ext.workflow.request.WorkflowAdminReassignRequest;
import io.github.atengk.solid.ext.workflow.request.WorkflowAdminTerminateRequest;
import io.github.atengk.solid.ext.workflow.request.WorkflowInstancePageQuery;
import io.github.atengk.solid.ext.workflow.service.WorkflowMonitorManageService;
import io.github.atengk.solid.ext.workflow.support.WorkflowOperatorContext;
import io.github.atengk.solid.ext.workflow.vo.WorkflowInstanceDetailVO;
import io.github.atengk.solid.ext.workflow.vo.WorkflowInstanceVO;
import io.github.atengk.solid.ext.workflow.vo.WorkflowTaskVO;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * 全租户审批实例监控排查及管理员特权干预（强制改派 / 强制终止）控制器。
 *
 * @author Ateng
 * @since 2026-12-15
 */
@Validated
@RestController
@RequestMapping("/admin/ext/workflow/manage")
@SaCheckLogin
@RequiredArgsConstructor
@ConditionalOnProperty(prefix = "ateng.solid.ext.workflow", name = "enabled", havingValue = "true")
public class WorkflowManageController {

    private final WorkflowWebOperatorResolver operatorResolver;
    private final WorkflowMonitorManageService monitorManageService;

    /**
     * 全租户分页查询流程实例列表。
     *
     * @param query 分页与过滤条件
     * @return 实例分页结果
     */
    @SaCheckPermission("ext:workflow:monitor")
    @GetMapping("/instances/page")
    public Result<PageResult<WorkflowInstanceVO>> page(@Valid WorkflowInstancePageQuery query) {
        WorkflowOperatorContext operator = operatorResolver.resolveCurrentOperator();
        return Result.success(monitorManageService.pageMonitorInstances(operator, query));
    }

    /**
     * 查看监控全量实例详情（不过滤 {@code HIDDEN} 字段并标红失效受派人待办）。
     *
     * @param instanceId 流程实例主键
     * @return 监控实例全量聚合详情
     */
    @SaCheckPermission("ext:workflow:monitor")
    @GetMapping("/instances/{instanceId:\\d+}")
    public Result<WorkflowInstanceDetailVO> detail(@PathVariable Long instanceId) {
        WorkflowOperatorContext operator = operatorResolver.resolveCurrentOperator();
        return Result.success(monitorManageService.getMonitorInstanceDetail(operator, instanceId));
    }

    /**
     * 管理员强制改派未决待办至同租户在职同事（必填原因 {@code 120013}）。
     *
     * @param taskId  待办任务主键
     * @param request 改派目标与原因说明
     * @return 更新后的待办任务视图
     */
    @OperateLog(module = "审批工作流", type = OperateTypeEnum.UPDATE, description = "管理员强制改派待办任务")
    @SaCheckPermission("ext:workflow:intervene")
    @PostMapping("/tasks/{taskId:\\d+}/reassign")
    public Result<WorkflowTaskVO> reassign(
            @PathVariable Long taskId,
            @Valid @RequestBody WorkflowAdminReassignRequest request
    ) {
        WorkflowOperatorContext operator = operatorResolver.resolveCurrentOperator();
        return Result.success(monitorManageService.reassignTask(operator, taskId, request));
    }

    /**
     * 管理员强制终止在途或退回中的流程实例（必填原因 {@code 120013}）。
     *
     * @param instanceId 流程实例主键
     * @param request    终止原因说明
     * @return 更新后的流程实例视图
     */
    @OperateLog(module = "审批工作流", type = OperateTypeEnum.UPDATE, description = "管理员强制终止流程实例")
    @SaCheckPermission("ext:workflow:intervene")
    @PostMapping("/instances/{instanceId:\\d+}/terminate")
    public Result<WorkflowInstanceVO> terminate(
            @PathVariable Long instanceId,
            @Valid @RequestBody(required = false) WorkflowAdminTerminateRequest request
    ) {
        WorkflowOperatorContext operator = operatorResolver.resolveCurrentOperator();
        return Result.success(monitorManageService.terminateInstance(operator, instanceId, request));
    }
}
