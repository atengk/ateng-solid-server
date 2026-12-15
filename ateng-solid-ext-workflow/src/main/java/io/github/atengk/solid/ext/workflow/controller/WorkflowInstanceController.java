package io.github.atengk.solid.ext.workflow.controller;

import cn.dev33.satoken.annotation.SaCheckLogin;
import cn.dev33.satoken.annotation.SaCheckPermission;
import cn.dev33.satoken.annotation.SaMode;
import io.github.atengk.boot.core.audit.OperateTypeEnum;
import io.github.atengk.boot.core.model.PageResult;
import io.github.atengk.boot.core.model.Result;
import io.github.atengk.boot.web.annotation.OperateLog;
import io.github.atengk.solid.ext.workflow.request.WorkflowInstancePageQuery;
import io.github.atengk.solid.ext.workflow.request.WorkflowInstanceResubmitRequest;
import io.github.atengk.solid.ext.workflow.request.WorkflowInstanceStartRequest;
import io.github.atengk.solid.ext.workflow.request.WorkflowInstanceWithdrawRequest;
import io.github.atengk.solid.ext.workflow.service.WorkflowRuntimeService;
import io.github.atengk.solid.ext.workflow.support.WorkflowOperatorContext;
import io.github.atengk.solid.ext.workflow.vo.WorkflowAvailableDefinitionVO;
import io.github.atengk.solid.ext.workflow.vo.WorkflowInstanceDetailVO;
import io.github.atengk.solid.ext.workflow.vo.WorkflowInstanceVO;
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

import java.util.List;

/**
 * 发起申请与个人视角流程实例流转控制器（含可用流程列表、发起、重提、撤回、我发起的分页及防 IDOR 详情）。
 *
 * @author Ateng
 * @since 2026-12-15
 */
@Validated
@RestController
@RequestMapping("/admin/ext/workflow")
@SaCheckLogin
@RequiredArgsConstructor
@ConditionalOnProperty(prefix = "ateng.solid.ext.workflow", name = "enabled", havingValue = "true")
public class WorkflowInstanceController {

    private final WorkflowWebOperatorResolver operatorResolver;
    private final WorkflowRuntimeService runtimeService;

    /**
     * 列出当前登录用户在当前工作租户下已发布且符合 {@code START} 节点发起范围的可用流程列表。
     *
     * @return 可发起流程列表
     */
    @SaCheckPermission("ext:workflow:start")
    @GetMapping("/definitions/available")
    public Result<List<WorkflowAvailableDefinitionVO>> availableDefinitions() {
        WorkflowOperatorContext operator = operatorResolver.resolveCurrentOperator();
        return Result.success(runtimeService.listAvailableDefinitions(operator));
    }

    /**
     * 发起新的审批流程实例（强校验观察态拦截、发起范围、自选审批人候选池与附件 {@code DRAFT -> BOUND} 绑定）。
     *
     * @param request 发起申请请求参数
     * @return 新建后的流程实例视图
     */
    @OperateLog(module = "审批工作流", type = OperateTypeEnum.INSERT, description = "发起审批流程实例")
    @SaCheckPermission("ext:workflow:start")
    @PostMapping("/instances/start")
    public Result<WorkflowInstanceVO> start(@Valid @RequestBody WorkflowInstanceStartRequest request) {
        WorkflowOperatorContext operator = operatorResolver.resolveCurrentOperator();
        return Result.success(runtimeService.startProcess(operator, request));
    }

    /**
     * 发起人修改并重新提交已退回至发起节点的流程实例。
     *
     * @param instanceId 流程实例主键
     * @param request    重提参数
     * @return 更新后的流程实例视图
     */
    @OperateLog(module = "审批工作流", type = OperateTypeEnum.UPDATE, description = "修改重提退回审批实例")
    @SaCheckPermission(value = {"ext:workflow:start", "ext:workflow:approve"}, mode = SaMode.OR)
    @PostMapping("/instances/{instanceId:\\d+}/resubmit")
    public Result<WorkflowInstanceVO> resubmit(
            @PathVariable Long instanceId,
            @Valid @RequestBody(required = false) WorkflowInstanceResubmitRequest request
    ) {
        WorkflowOperatorContext operator = operatorResolver.resolveCurrentOperator();
        return Result.success(runtimeService.resubmitProcess(operator, instanceId, request));
    }

    /**
     * 发起人撤回允许撤回状态内的流程实例。
     *
     * @param instanceId 流程实例主键
     * @param request    撤回附言参数
     * @return 撤回后的流程实例视图
     */
    @OperateLog(module = "审批工作流", type = OperateTypeEnum.UPDATE, description = "撤回在途审批实例")
    @SaCheckPermission(value = {"ext:workflow:start", "ext:workflow:approve"}, mode = SaMode.OR)
    @PostMapping("/instances/{instanceId:\\d+}/withdraw")
    public Result<WorkflowInstanceVO> withdraw(
            @PathVariable Long instanceId,
            @Valid @RequestBody(required = false) WorkflowInstanceWithdrawRequest request
    ) {
        WorkflowOperatorContext operator = operatorResolver.resolveCurrentOperator();
        return Result.success(runtimeService.withdrawProcess(operator, instanceId, request));
    }

    /**
     * 分页查询「我发起的」流程实例列表。
     *
     * @param query 分页与过滤参数
     * @return 我发起的分页结果
     */
    @SaCheckPermission(value = {"ext:workflow:start", "ext:workflow:approve"}, mode = SaMode.OR)
    @GetMapping("/instances/my-started/page")
    public Result<PageResult<WorkflowInstanceVO>> myStartedPage(@Valid WorkflowInstancePageQuery query) {
        WorkflowOperatorContext operator = operatorResolver.resolveCurrentOperator();
        return Result.success(runtimeService.pageMyStartedInstances(operator, query));
    }

    /**
     * 个人视角获取流程实例聚合详情（严格执行参与人 IDOR 校验与读侧 {@code HIDDEN} 字段剥离）。
     *
     * @param instanceId 流程实例主键
     * @return 个人视角实例详情视图
     */
    @SaCheckPermission(value = {"ext:workflow:start", "ext:workflow:approve", "ext:workflow:monitor"}, mode = SaMode.OR)
    @GetMapping("/instances/{instanceId:\\d+}")
    public Result<WorkflowInstanceDetailVO> detail(@PathVariable Long instanceId) {
        WorkflowOperatorContext operator = operatorResolver.resolveCurrentOperator();
        return Result.success(runtimeService.getPersonalInstanceDetail(operator, instanceId));
    }
}
