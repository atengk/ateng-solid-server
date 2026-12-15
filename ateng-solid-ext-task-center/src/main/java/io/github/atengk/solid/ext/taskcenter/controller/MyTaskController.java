package io.github.atengk.solid.ext.taskcenter.controller;

import cn.dev33.satoken.annotation.SaCheckLogin;
import io.github.atengk.boot.core.audit.OperateTypeEnum;
import io.github.atengk.boot.core.model.PageResult;
import io.github.atengk.boot.core.model.Result;
import io.github.atengk.boot.web.annotation.OperateLog;
import io.github.atengk.boot.web.ratelimit.annotation.LimitType;
import io.github.atengk.boot.web.ratelimit.annotation.RateLimiter;
import io.github.atengk.solid.ext.taskcenter.request.MyTaskPageQuery;
import io.github.atengk.solid.ext.taskcenter.request.TaskCreateRequest;
import io.github.atengk.solid.ext.taskcenter.service.MyTaskService;
import io.github.atengk.solid.ext.taskcenter.support.TaskOperatorContext;
import io.github.atengk.solid.ext.taskcenter.vo.TaskCreateVO;
import io.github.atengk.solid.ext.taskcenter.vo.TaskDetailVO;
import io.github.atengk.solid.ext.taskcenter.vo.TaskDownloadUrlVO;
import io.github.atengk.solid.ext.taskcenter.vo.TaskItemVO;
import io.github.atengk.solid.ext.taskcenter.vo.TaskRecentOverviewVO;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * 个人异步任务提交、自服务跟踪、取消、短链下载与只读重跑控制器（路由前缀：{@code /admin/ext/task-center/my/tasks}）。
 *
 * @author Ateng
 * @since 2026-12-15
 */
@Validated
@RestController
@RequestMapping("/admin/ext/task-center/my/tasks")
@SaCheckLogin
@RequiredArgsConstructor
@ConditionalOnProperty(prefix = "ateng.solid.ext.task-center", name = "enabled", havingValue = "true")
public class MyTaskController {

    private final TaskWebOperatorResolver operatorResolver;
    private final MyTaskService myTaskService;

    /**
     * 提交新异步任务（导入任务在此处一步原子消费 {@code uploadToken} 并执行四步安全闸）。
     *
     * @param request 任务提交请求
     * @return 任务提交回执（与前端 {@code AsyncExportReceipt} 对齐）
     */
    @RateLimiter(limitType = LimitType.USER, key = "'ext:task-center:create'", count = 30, time = 60)
    @OperateLog(
            module = "异步任务中心",
            type = OperateTypeEnum.INSERT,
            description = "提交异步任务",
            excludeParams = {"params"}
    )
    @PostMapping
    public Result<TaskCreateVO> create(@Valid @RequestBody TaskCreateRequest request) {
        TaskOperatorContext operator = operatorResolver.resolveCurrentOperator();
        return Result.success(myTaskService.createTask(operator, request));
    }

    /**
     * 分页查询当前用户本人在当前工作租户下的异步任务列表（仅返回脱敏视图并叠加 Redis 热进度）。
     *
     * @param query 分页与筛选参数
     * @return 标准分页结果
     */
    @GetMapping("/page")
    public Result<PageResult<TaskItemVO>> page(@Valid MyTaskPageQuery query) {
        TaskOperatorContext operator = operatorResolver.resolveCurrentOperator();
        return Result.success(myTaskService.pageMyTasks(operator, query));
    }

    /**
     * 查询顶栏轻量抽屉使用的近期个人任务概览（进行中优先，上限 20 条）。
     *
     * @param limit 返回条数上限
     * @return 近期任务概览
     */
    @GetMapping("/recent")
    public Result<TaskRecentOverviewVO> recent(@RequestParam(required = false) Integer limit) {
        TaskOperatorContext operator = operatorResolver.resolveCurrentOperator();
        return Result.success(myTaskService.recentMyTasks(operator, limit));
    }

    /**
     * 查询本人单条异步任务详情（含脱敏参数摘要与前 200 条纠错预览，严禁暴露密文参数）。
     *
     * @param id 任务主键
     * @return 任务详情视图
     */
    @GetMapping("/{id:\\d+}")
    public Result<TaskDetailVO> detail(@PathVariable Long id) {
        TaskOperatorContext operator = operatorResolver.resolveCurrentOperator();
        return Result.success(myTaskService.getMyTaskDetail(operator, id));
    }

    /**
     * 取消本人名下尚处于 {@code PENDING}/{@code RUNNING} 的异步任务。
     *
     * @param id 任务主键
     * @return 空成功响应
     */
    @OperateLog(module = "异步任务中心", type = OperateTypeEnum.UPDATE, description = "取消个人异步任务")
    @PostMapping("/{id:\\d+}/cancel")
    public Result<Void> cancel(@PathVariable Long id) {
        TaskOperatorContext operator = operatorResolver.resolveCurrentOperator();
        myTaskService.cancelMyTask(operator, id);
        return Result.success();
    }

    /**
     * 为本人任务现签 5 分钟产物下载短链（强制 {@code Content-Disposition: attachment}）。
     *
     * @param id 任务主键
     * @return 下载短链及文件元信息
     */
    @GetMapping("/{id:\\d+}/download-url")
    public Result<TaskDownloadUrlVO> downloadUrl(@PathVariable Long id) {
        TaskOperatorContext operator = operatorResolver.resolveCurrentOperator();
        return Result.success(myTaskService.createMyDownloadUrl(operator, id));
    }

    /**
     * 对已达终态的本人可重跑只读任务创建独立不可变重跑任务。
     *
     * @param id 来源任务主键
     * @return 新建任务提交回执
     */
    @RateLimiter(limitType = LimitType.USER, key = "'ext:task-center:rerun'", count = 20, time = 60)
    @OperateLog(module = "异步任务中心", type = OperateTypeEnum.INSERT, description = "重跑个人异步任务")
    @PostMapping("/{id:\\d+}/rerun")
    public Result<TaskCreateVO> rerun(@PathVariable Long id) {
        TaskOperatorContext operator = operatorResolver.resolveCurrentOperator();
        return Result.success(myTaskService.rerunMyTask(operator, id));
    }
}
