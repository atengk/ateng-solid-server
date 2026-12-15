package io.github.atengk.solid.ext.taskcenter.controller;

import cn.dev33.satoken.annotation.SaCheckLogin;
import cn.dev33.satoken.annotation.SaCheckPermission;
import io.github.atengk.boot.core.audit.OperateTypeEnum;
import io.github.atengk.boot.core.model.PageResult;
import io.github.atengk.boot.core.model.Result;
import io.github.atengk.boot.web.annotation.OperateLog;
import io.github.atengk.solid.ext.taskcenter.request.ManageTaskPageQuery;
import io.github.atengk.solid.ext.taskcenter.request.TaskForceCancelRequest;
import io.github.atengk.solid.ext.taskcenter.service.ManageTaskService;
import io.github.atengk.solid.ext.taskcenter.support.TaskOperatorContext;
import io.github.atengk.solid.ext.taskcenter.vo.TaskDetailVO;
import io.github.atengk.solid.ext.taskcenter.vo.TaskItemVO;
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
 * 全租户异步任务只读台账与强制中断治理控制器（路由前缀：{@code /admin/ext/task-center/manage/tasks}）。
 * <p>
 * 物理不暴露产物下载与重跑端点，严禁管理台角色借治理接口跨人下载业务数据产物或绕过数据权限。
 * </p>
 *
 * @author Ateng
 * @since 2026-12-15
 */
@Validated
@RestController
@RequestMapping("/admin/ext/task-center/manage/tasks")
@SaCheckLogin
@SaCheckPermission("ext:task-center:manage")
@RequiredArgsConstructor
@ConditionalOnProperty(prefix = "ateng.solid.ext.task-center", name = "enabled", havingValue = "true")
public class ManageTaskController {

    private final TaskWebOperatorResolver operatorResolver;
    private final ManageTaskService manageTaskService;

    /**
     * 分页查询当前工作租户全员脱敏任务列表（{@code canDownload} 与 {@code canRerun} 恒为 {@code false}）。
     *
     * @param query 分页筛选条件
     * @return 标准分页结果
     */
    @GetMapping("/page")
    public Result<PageResult<TaskItemVO>> page(@Valid ManageTaskPageQuery query) {
        TaskOperatorContext operator = operatorResolver.resolveCurrentOperator();
        return Result.success(manageTaskService.pageTenantTasks(operator, query));
    }

    /**
     * 查看当前工作租户任意任务脱敏详情（零 {@code paramsJson}，禁止下载与重跑）。
     *
     * @param id 任务主键
     * @return 脱敏任务详情视图
     */
    @GetMapping("/{id:\\d+}")
    public Result<TaskDetailVO> detail(@PathVariable Long id) {
        TaskOperatorContext operator = operatorResolver.resolveCurrentOperator();
        return Result.success(manageTaskService.getTenantTaskDetail(operator, id));
    }

    /**
     * 强制取消当前工作租户下任意尚处于未决态的异步任务并跨节点唤醒中断。
     *
     * @param id      任务主键
     * @param request 可选强制取消原因备注
     * @return 空成功响应
     */
    @OperateLog(module = "异步任务中心", type = OperateTypeEnum.UPDATE, description = "管理员强制取消异步任务")
    @PostMapping("/{id:\\d+}/cancel")
    public Result<Void> forceCancel(
            @PathVariable Long id,
            @Valid @RequestBody(required = false) TaskForceCancelRequest request
    ) {
        TaskOperatorContext operator = operatorResolver.resolveCurrentOperator();
        manageTaskService.forceCancelTask(operator, id, request != null ? request.getReason() : null);
        return Result.success();
    }
}
