package io.github.atengk.solid.ext.workflow.controller;

import cn.dev33.satoken.annotation.SaCheckLogin;
import cn.dev33.satoken.annotation.SaCheckPermission;
import cn.dev33.satoken.annotation.SaMode;
import io.github.atengk.boot.core.audit.OperateTypeEnum;
import io.github.atengk.boot.core.model.PageResult;
import io.github.atengk.boot.core.model.Result;
import io.github.atengk.boot.web.annotation.OperateLog;
import io.github.atengk.solid.ext.workflow.request.WorkflowApproveTaskRequest;
import io.github.atengk.solid.ext.workflow.request.WorkflowBatchApproveRequest;
import io.github.atengk.solid.ext.workflow.request.WorkflowCcPageQuery;
import io.github.atengk.solid.ext.workflow.request.WorkflowCcProcessRequest;
import io.github.atengk.solid.ext.workflow.request.WorkflowCcReadBatchRequest;
import io.github.atengk.solid.ext.workflow.request.WorkflowRejectTaskRequest;
import io.github.atengk.solid.ext.workflow.request.WorkflowReturnTaskRequest;
import io.github.atengk.solid.ext.workflow.request.WorkflowTaskPageQuery;
import io.github.atengk.solid.ext.workflow.request.WorkflowTransferTaskRequest;
import io.github.atengk.solid.ext.workflow.service.WorkflowBatchApproveService;
import io.github.atengk.solid.ext.workflow.service.WorkflowRuntimeService;
import io.github.atengk.solid.ext.workflow.support.WorkflowOperatorContext;
import io.github.atengk.solid.ext.workflow.vo.WorkflowBatchApproveResultVO;
import io.github.atengk.solid.ext.workflow.vo.WorkflowCcRecordVO;
import io.github.atengk.solid.ext.workflow.vo.WorkflowInstanceVO;
import io.github.atengk.solid.ext.workflow.vo.WorkflowReturnableNodeVO;
import io.github.atengk.solid.ext.workflow.vo.WorkflowTaskDetailVO;
import io.github.atengk.solid.ext.workflow.vo.WorkflowTaskVO;
import io.github.atengk.solid.ext.workflow.vo.WorkflowWorkbenchCountsVO;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

/**
 * 我的审批工作台、待办办理、退回转办、人工抄送及收件箱阅读控制器。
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
public class WorkflowWorkbenchController {

    private final WorkflowWebOperatorResolver operatorResolver;
    private final WorkflowRuntimeService runtimeService;
    private final WorkflowBatchApproveService batchApproveService;

    /**
     * 分页查询「待我审批」任务列表。
     *
     * @param query 分页与过滤条件
     * @return 待办任务分页结果
     */
    @SaCheckPermission("ext:workflow:approve")
    @GetMapping("/tasks/todo/page")
    public Result<PageResult<WorkflowTaskVO>> todoPage(@Valid WorkflowTaskPageQuery query) {
        WorkflowOperatorContext operator = operatorResolver.resolveCurrentOperator();
        return Result.success(runtimeService.pageTodoTasks(operator, query));
    }

    /**
     * 分页查询「我已审批」任务列表。
     *
     * @param query 分页与过滤条件
     * @return 已办任务分页结果
     */
    @SaCheckPermission("ext:workflow:approve")
    @GetMapping("/tasks/done/page")
    public Result<PageResult<WorkflowTaskVO>> donePage(@Valid WorkflowTaskPageQuery query) {
        WorkflowOperatorContext operator = operatorResolver.resolveCurrentOperator();
        return Result.success(runtimeService.pageDoneTasks(operator, query));
    }

    /**
     * 统计工作台待我审批、未读抄送及退回待重提 Tab 徽标数量。
     *
     * @return 工作台数量统计视图
     */
    @SaCheckPermission(value = {"ext:workflow:start", "ext:workflow:approve"}, mode = SaMode.OR)
    @GetMapping("/tasks/workbench-counts")
    public Result<WorkflowWorkbenchCountsVO> workbenchCounts() {
        WorkflowOperatorContext operator = operatorResolver.resolveCurrentOperator();
        return Result.success(runtimeService.getWorkbenchCounts(operator));
    }

    /**
     * 查看待办办理抽屉详情（精确按当前节点剥离 {@code HIDDEN} 表单字段并给出动作策略）。
     *
     * @param taskId 任务主键
     * @return 任务办理详情视图
     */
    @SaCheckPermission("ext:workflow:approve")
    @GetMapping("/tasks/{taskId:\\d+}")
    public Result<WorkflowTaskDetailVO> taskDetail(@PathVariable Long taskId) {
        WorkflowOperatorContext operator = operatorResolver.resolveCurrentOperator();
        return Result.success(runtimeService.getTaskDetail(operator, taskId));
    }

    /**
     * 同意通过审批待办（拦截跨租户观察态、支持附带节点可写表单编辑与 {@code DRAFT -> BOUND} 附件绑定）。
     *
     * @param taskId  待办任务主键
     * @param request 审批参数
     * @return 更新后的流程实例视图
     */
    @OperateLog(module = "审批工作流", type = OperateTypeEnum.UPDATE, description = "同意通过审批待办")
    @SaCheckPermission("ext:workflow:approve")
    @PostMapping("/tasks/{taskId:\\d+}/approve")
    public Result<WorkflowInstanceVO> approve(
            @PathVariable Long taskId,
            @Valid @RequestBody(required = false) WorkflowApproveTaskRequest request
    ) {
        WorkflowOperatorContext operator = operatorResolver.resolveCurrentOperator();
        return Result.success(runtimeService.approveTask(operator, taskId, request));
    }

    /**
     * 快捷批量同意无必填表单待办（单次上限 20 条，逐条独立事务隔离单条失败不回滚整批）。
     *
     * @param request 批量同意任务主键与统一意见参数
     * @return 聚合汇总与逐条执行明细视图
     */
    @OperateLog(module = "审批工作流", type = OperateTypeEnum.UPDATE, description = "快捷批量同意审批待办")
    @SaCheckPermission("ext:workflow:approve")
    @PostMapping("/tasks/batch-approve")
    public Result<WorkflowBatchApproveResultVO> batchApprove(
            @Valid @RequestBody WorkflowBatchApproveRequest request
    ) {
        WorkflowOperatorContext operator = operatorResolver.resolveCurrentOperator();
        return Result.success(batchApproveService.batchApprove(operator, request));
    }

    /**
     * 驳回终止流程审批待办（校 {@code allowReject} 策略）。
     *
     * @param taskId  待办任务主键
     * @param request 驳回原因参数
     * @return 更新后的流程实例视图
     */
    @OperateLog(module = "审批工作流", type = OperateTypeEnum.UPDATE, description = "驳回终止审批待办")
    @SaCheckPermission("ext:workflow:approve")
    @PostMapping("/tasks/{taskId:\\d+}/reject")
    public Result<WorkflowInstanceVO> reject(
            @PathVariable Long taskId,
            @Valid @RequestBody(required = false) WorkflowRejectTaskRequest request
    ) {
        WorkflowOperatorContext operator = operatorResolver.resolveCurrentOperator();
        return Result.success(runtimeService.rejectTask(operator, taskId, request));
    }

    /**
     * 计算当前待办在 {@code allowReturn} 与 {@code returnScope} 约束下的合法可退回节点清单。
     *
     * @param taskId 待办任务主键
     * @return 可退回节点列表
     */
    @SaCheckPermission("ext:workflow:approve")
    @GetMapping("/tasks/{taskId:\\d+}/returnable-nodes")
    public Result<List<WorkflowReturnableNodeVO>> returnableNodes(@PathVariable Long taskId) {
        WorkflowOperatorContext operator = operatorResolver.resolveCurrentOperator();
        return Result.success(runtimeService.getReturnableNodes(operator, taskId));
    }

    /**
     * 退回指定前置审批节点或 {@code START} 节点。
     *
     * @param taskId  待办任务主键
     * @param request 退回目标与意见参数
     * @return 更新后的流程实例视图
     */
    @OperateLog(module = "审批工作流", type = OperateTypeEnum.UPDATE, description = "退回审批待办至前置节点")
    @SaCheckPermission("ext:workflow:approve")
    @PostMapping("/tasks/{taskId:\\d+}/return")
    public Result<WorkflowInstanceVO> returnTask(
            @PathVariable Long taskId,
            @Valid @RequestBody WorkflowReturnTaskRequest request
    ) {
        WorkflowOperatorContext operator = operatorResolver.resolveCurrentOperator();
        return Result.success(runtimeService.returnTask(operator, taskId, request));
    }

    /**
     * 转办本人待办给同工作租户在职同事。
     *
     * @param taskId  待办任务主键
     * @param request 转办目标与说明
     * @return 更新后的待办任务视图
     */
    @OperateLog(module = "审批工作流", type = OperateTypeEnum.UPDATE, description = "转办审批待办任务")
    @SaCheckPermission("ext:workflow:approve")
    @PostMapping("/tasks/{taskId:\\d+}/transfer")
    public Result<WorkflowTaskVO> transfer(
            @PathVariable Long taskId,
            @Valid @RequestBody WorkflowTransferTaskRequest request
    ) {
        WorkflowOperatorContext operator = operatorResolver.resolveCurrentOperator();
        return Result.success(runtimeService.transferTask(operator, taskId, request));
    }

    /**
     * 人工抄送指定流程实例给同工作租户在职同事。
     *
     * @param instanceId 流程实例主键
     * @param request    抄送目标列表与附言
     * @return 空成功响应
     */
    @OperateLog(module = "审批工作流", type = OperateTypeEnum.INSERT, description = "人工抄送审批流程")
    @SaCheckPermission("ext:workflow:approve")
    @PostMapping("/instances/{instanceId:\\d+}/cc")
    public Result<Void> cc(
            @PathVariable Long instanceId,
            @Valid @RequestBody WorkflowCcProcessRequest request
    ) {
        WorkflowOperatorContext operator = operatorResolver.resolveCurrentOperator();
        runtimeService.ccProcess(operator, instanceId, request);
        return Result.success();
    }

    /**
     * 分页查询「抄送给我」收件箱记录列表。
     *
     * @param query 分页与过滤参数
     * @return 抄送记录分页结果
     */
    @SaCheckPermission("ext:workflow:approve")
    @GetMapping("/cc/page")
    public Result<PageResult<WorkflowCcRecordVO>> ccPage(@Valid WorkflowCcPageQuery query) {
        WorkflowOperatorContext operator = operatorResolver.resolveCurrentOperator();
        return Result.success(runtimeService.pageCcRecords(operator, query));
    }

    /**
     * 标记单条本人收到的抄送记录为已读。
     *
     * @param ccId 抄送记录主键
     * @return 空成功响应
     */
    @SaCheckPermission("ext:workflow:approve")
    @PutMapping("/cc/{ccId:\\d+}/read")
    public Result<Void> markCcRead(@PathVariable Long ccId) {
        WorkflowOperatorContext operator = operatorResolver.resolveCurrentOperator();
        runtimeService.markCcRead(operator, ccId);
        return Result.success();
    }

    /**
     * 批量标记当前用户收到的抄送记录为已读。
     *
     * @param request 抄送记录主键列表
     * @return 实际更新条数
     */
    @SaCheckPermission("ext:workflow:approve")
    @PutMapping("/cc/read-batch")
    public Result<Integer> markCcReadBatch(@Valid @RequestBody WorkflowCcReadBatchRequest request) {
        WorkflowOperatorContext operator = operatorResolver.resolveCurrentOperator();
        return Result.success(runtimeService.markCcReadBatch(operator, request.getCcIds()));
    }
}
