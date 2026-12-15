package io.github.atengk.solid.ext.taskcenter.controller;

import cn.dev33.satoken.annotation.SaCheckLogin;
import io.github.atengk.boot.core.exception.BusinessException;
import io.github.atengk.boot.core.model.Result;
import io.github.atengk.boot.web.ratelimit.annotation.LimitType;
import io.github.atengk.boot.web.ratelimit.annotation.RateLimiter;
import io.github.atengk.solid.ext.taskcenter.enums.ExtTaskCenterResultCode;
import io.github.atengk.solid.ext.taskcenter.request.TaskUploadAbortRequest;
import io.github.atengk.solid.ext.taskcenter.request.TaskUploadInitRequest;
import io.github.atengk.solid.ext.taskcenter.service.MyTaskService;
import io.github.atengk.solid.ext.taskcenter.service.TaskUploadService;
import io.github.atengk.solid.ext.taskcenter.support.TaskOperatorContext;
import io.github.atengk.solid.ext.taskcenter.vo.TaskHandlerMetaVO;
import io.github.atengk.solid.ext.taskcenter.vo.TaskUploadInitVO;
import io.github.atengk.solid.ext.taskcenter.vo.TaskUploadPartVO;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.http.MediaType;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.io.IOException;
import java.io.InputStream;
import java.util.List;

/**
 * 个人异步任务处理器目录查询与三模源文件上传控制器（路由前缀：{@code /admin/ext/task-center/my}）。
 *
 * @author Ateng
 * @since 2026-12-15
 */
@Validated
@RestController
@RequestMapping("/admin/ext/task-center/my")
@SaCheckLogin
@RequiredArgsConstructor
@ConditionalOnProperty(prefix = "ateng.solid.ext.task-center", name = "enabled", havingValue = "true")
public class MyTaskUploadController {

    private final TaskWebOperatorResolver operatorResolver;
    private final MyTaskService myTaskService;
    private final TaskUploadService taskUploadService;

    /**
     * 列出当前登录用户在当前工作租户下拥有执行权限的异步任务处理器元数据列表。
     *
     * @return 有权使用的处理器元数据列表
     */
    @GetMapping("/handlers")
    public Result<List<TaskHandlerMetaVO>> handlers() {
        TaskOperatorContext operator = operatorResolver.resolveCurrentOperator();
        return Result.success(myTaskService.listPermittedHandlers(operator));
    }

    /**
     * 初始化异步导入源文件三模自适应上传会话（单直传 / 分片直传 / 服务端流式代理）。
     *
     * @param request 上传初始化声明参数
     * @return 上传会话令牌与直传/代理调度信息
     */
    @RateLimiter(limitType = LimitType.USER, key = "'ext:task-center:upload:init'", count = 60, time = 60)
    @PostMapping("/upload/init")
    public Result<TaskUploadInitVO> initUpload(@Valid @RequestBody TaskUploadInitRequest request) {
        TaskOperatorContext operator = operatorResolver.resolveCurrentOperator();
        return Result.success(taskUploadService.initUpload(operator, request));
    }

    /**
     * 服务端代理流式分片上传入口（免记录操作日志，避免二进制正文刷屏）。
     *
     * @param uploadToken 上传会话令牌
     * @param partNumber  1-based 分片序号
     * @param request     原始二进制流请求对象
     * @return 分片上传回执
     */
    @PutMapping(
            value = "/upload/proxy/{uploadToken}/{partNumber:\\d+}",
            consumes = MediaType.APPLICATION_OCTET_STREAM_VALUE
    )
    public Result<TaskUploadPartVO> uploadProxyPart(
            @PathVariable String uploadToken,
            @PathVariable int partNumber,
            HttpServletRequest request
    ) {
        TaskOperatorContext operator = operatorResolver.resolveCurrentOperator();
        long declaredLength = request.getContentLengthLong();
        try (InputStream bodyStream = request.getInputStream()) {
            return Result.success(taskUploadService.uploadProxyPart(
                    operator, uploadToken, partNumber, declaredLength, bodyStream
            ));
        } catch (IOException ex) {
            throw new BusinessException(
                    ExtTaskCenterResultCode.TASK_UPLOAD_PART_INVALID, "读取代理上传分片数据流失败", ex);
        }
    }

    /**
     * 幂等中止指定上传会话并即时清理未决分片与残留存储对象。
     *
     * @param request 中止上传请求
     * @return 空成功响应
     */
    @PostMapping("/upload/abort")
    public Result<Void> abortUpload(@Valid @RequestBody TaskUploadAbortRequest request) {
        TaskOperatorContext operator = operatorResolver.resolveCurrentOperator();
        taskUploadService.abortUpload(operator, request.getUploadToken());
        return Result.success();
    }
}
