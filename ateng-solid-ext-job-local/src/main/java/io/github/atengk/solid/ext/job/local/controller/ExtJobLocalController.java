package io.github.atengk.solid.ext.job.local.controller;

import cn.dev33.satoken.annotation.SaCheckPermission;
import io.github.atengk.boot.core.audit.OperateTypeEnum;
import io.github.atengk.boot.core.model.PageResult;
import io.github.atengk.boot.core.model.Result;
import io.github.atengk.boot.web.annotation.OperateLog;
import io.github.atengk.boot.web.idempotent.annotation.Idempotent;
import io.github.atengk.boot.web.ratelimit.annotation.LimitType;
import io.github.atengk.boot.web.ratelimit.annotation.RateLimiter;
import io.github.atengk.solid.ext.job.local.request.JobCreateRequest;
import io.github.atengk.solid.ext.job.local.request.JobLogCleanRequest;
import io.github.atengk.solid.ext.job.local.request.JobLogPageQueryRequest;
import io.github.atengk.solid.ext.job.local.request.JobPageQueryRequest;
import io.github.atengk.solid.ext.job.local.request.JobStatusUpdateRequest;
import io.github.atengk.solid.ext.job.local.request.JobTriggerRequest;
import io.github.atengk.solid.ext.job.local.request.JobUpdateRequest;
import io.github.atengk.solid.ext.job.local.service.ExtJobLocalLogService;
import io.github.atengk.solid.ext.job.local.service.ExtJobLocalManageService;
import io.github.atengk.solid.ext.job.local.vo.CronPreviewVO;
import io.github.atengk.solid.ext.job.local.vo.JobClusterStatusVO;
import io.github.atengk.solid.ext.job.local.vo.JobDetailVO;
import io.github.atengk.solid.ext.job.local.vo.JobHandlerOptionVO;
import io.github.atengk.solid.ext.job.local.vo.JobInfoVO;
import io.github.atengk.solid.ext.job.local.vo.JobLogCleanResultVO;
import io.github.atengk.solid.ext.job.local.vo.JobLogDetailVO;
import io.github.atengk.solid.ext.job.local.vo.JobLogVO;
import io.github.atengk.solid.ext.job.local.vo.JobTriggerAcceptedVO;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

/**
 * 平台轻量定时任务与执行日志管理控制器（路由前缀：{@code /admin/ext/job-local}），
 * 仅在 {@code ateng.solid.ext.job-local.enabled=true} 时装配。
 *
 * @author Ateng
 * @since 2026-12-08
 */
@RestController
@RequestMapping("/admin/ext/job-local")
@RequiredArgsConstructor
@ConditionalOnProperty(prefix = "ateng.solid.ext.job-local", name = "enabled", havingValue = "true")
public class ExtJobLocalController {

    private final ExtJobLocalManageService extJobLocalManageService;
    private final ExtJobLocalLogService extJobLocalLogService;

    /**
     * 分页查询平台定时任务台账（含运行态实时观测信息）。
     *
     * @param query 分页与筛选参数
     * @return 任务分页视图
     */
    @SaCheckPermission("ext:job-local:list")
    @GetMapping("/page")
    public Result<PageResult<JobInfoVO>> page(@Valid JobPageQueryRequest query) {
        return Result.success(extJobLocalManageService.pageJobs(query));
    }

    /**
     * 查询单条定时任务完整详情。
     *
     * @param id 任务主键
     * @return 任务详情视图
     */
    @SaCheckPermission("ext:job-local:list")
    @GetMapping("/{id:\\d+}")
    public Result<JobDetailVO> detail(@PathVariable Long id) {
        return Result.success(extJobLocalManageService.getJobDetail(id));
    }

    /**
     * 新增白名单动态定时任务并立即装载触发集群同步。
     *
     * @param request 新增任务请求体
     * @return 新建任务雪花主键
     */
    @SaCheckPermission("ext:job-local:create")
    @Idempotent
    @OperateLog(module = "定时任务", type = OperateTypeEnum.INSERT, description = "新增定时任务")
    @PostMapping
    public Result<Long> create(@Valid @RequestBody JobCreateRequest request) {
        return Result.success(extJobLocalManageService.createJob(request));
    }

    /**
     * 修改定时任务配置（静态任务仅限触发规则与描述，动态任务全量可调）。
     *
     * @param id      任务主键
     * @param request 修改请求体
     * @return 空成功响应
     */
    @SaCheckPermission("ext:job-local:update")
    @OperateLog(module = "定时任务", type = OperateTypeEnum.UPDATE, description = "修改定时任务")
    @PutMapping("/{id:\\d+}")
    public Result<Void> update(@PathVariable Long id, @Valid @RequestBody JobUpdateRequest request) {
        extJobLocalManageService.updateJob(id, request);
        return Result.success();
    }

    /**
     * 批量软删除定时任务（仍在调度中的静态注解任务不允许删除）。
     *
     * @param ids 逗号分隔雪花主键串
     * @return 空成功响应
     */
    @SaCheckPermission("ext:job-local:delete")
    @OperateLog(module = "定时任务", type = OperateTypeEnum.DELETE, description = "删除定时任务")
    @DeleteMapping("/{ids:[0-9,]+}")
    public Result<Void> delete(@PathVariable String ids) {
        extJobLocalManageService.deleteJobs(ids);
        return Result.success();
    }

    /**
     * 切换定时任务运行生命周期状态（{@code RUNNING} / {@code PAUSED}）。
     *
     * @param id      任务主键
     * @param request 状态更新请求体
     * @return 空成功响应
     */
    @SaCheckPermission("ext:job-local:update")
    @OperateLog(module = "定时任务", type = OperateTypeEnum.UPDATE, description = "切换定时任务状态")
    @PutMapping("/{id:\\d+}/status")
    public Result<Void> updateStatus(
            @PathVariable Long id,
            @Valid @RequestBody JobStatusUpdateRequest request
    ) {
        extJobLocalManageService.updateStatus(id, request);
        return Result.success();
    }

    /**
     * 异步手动触发定时任务单次执行（暂停态亦允许手动试跑）。
     *
     * @param id      任务主键
     * @param request 可选参数与目标租户主键
     * @return 异步受理回执
     */
    @SaCheckPermission("ext:job-local:trigger")
    @RateLimiter(limitType = LimitType.USER, key = "'ext:job-local:trigger'", count = 30, time = 60)
    @OperateLog(module = "定时任务", type = OperateTypeEnum.OTHER, description = "手动触发定时任务")
    @PostMapping("/{id:\\d+}/trigger")
    public Result<JobTriggerAcceptedVO> trigger(
            @PathVariable Long id,
            @RequestBody(required = false) JobTriggerRequest request
    ) {
        return Result.success(extJobLocalManageService.triggerJob(id, request));
    }

    /**
     * 获取当前节点注册的受管白名单任务处理器选项清单。
     *
     * @return 白名单处理器清单
     */
    @SaCheckPermission("ext:job-local:list")
    @GetMapping("/handlers")
    public Result<List<JobHandlerOptionVO>> handlers() {
        return Result.success(extJobLocalManageService.listHandlers());
    }

    /**
     * 校验并预演 Cron 表达式未来触发时间列表（支持按任务级或引擎默认时区推演）。
     *
     * @param cron  标准 Spring 6 位 Cron 表达式
     * @param count 预演条数（默认 5，范围 1~20）
     * @param zone  可选目标调度时区标识（为空沿用引擎默认时区）
     * @return Cron 预演视图
     */
    @SaCheckPermission("ext:job-local:list")
    @GetMapping("/cron-preview")
    public Result<CronPreviewVO> cronPreview(
            @RequestParam("cron") String cron,
            @RequestParam(value = "count", required = false) Integer count,
            @RequestParam(value = "zone", required = false) String zone
    ) {
        return Result.success(extJobLocalManageService.previewCron(cron, count, zone));
    }

    /**
     * 查询当前节点的集群锁类型、同步广播驱动及异步日志队列监控指标。
     *
     * @return 集群状态快照
     */
    @SaCheckPermission("ext:job-local:list")
    @GetMapping("/cluster-status")
    public Result<JobClusterStatusVO> clusterStatus() {
        return Result.success(extJobLocalManageService.getClusterStatus());
    }

    /**
     * 分页查询定时任务执行历史日志（列表不返回大文本堆栈与日志正文）。
     *
     * @param query 分页与筛选参数
     * @return 日志分页视图
     */
    @SaCheckPermission("ext:job-local:log")
    @GetMapping("/logs/page")
    public Result<PageResult<JobLogVO>> logsPage(@Valid JobLogPageQueryRequest query) {
        return Result.success(extJobLocalLogService.pageLogs(query));
    }

    /**
     * 查询单条任务执行日志完整详情（含异常堆栈与逐行执行日志）。
     *
     * @param logId 日志雪花主键
     * @return 日志详情视图
     */
    @SaCheckPermission("ext:job-local:log")
    @GetMapping("/logs/{logId:\\d+}")
    public Result<JobLogDetailVO> logDetail(@PathVariable Long logId) {
        return Result.success(extJobLocalLogService.getLogDetail(logId));
    }

    /**
     * 手工执行一轮有界 ANSI 两步分批物理清理历史日志（保留天数强制 1~365）。
     *
     * @param request 清理请求体
     * @return 清理统计结果
     */
    @SaCheckPermission("ext:job-local:delete")
    @OperateLog(module = "定时任务", type = OperateTypeEnum.CLEAN, description = "清理定时任务历史日志")
    @PostMapping("/logs/clean")
    public Result<JobLogCleanResultVO> cleanLogs(@Valid @RequestBody JobLogCleanRequest request) {
        return Result.success(extJobLocalLogService.cleanLogs(request));
    }
}
