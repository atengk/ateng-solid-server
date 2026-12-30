package io.github.atengk.solid.ext.file.controller;

import cn.dev33.satoken.annotation.SaCheckPermission;
import io.github.atengk.boot.core.audit.OperateTypeEnum;
import io.github.atengk.boot.core.model.Result;
import io.github.atengk.boot.web.annotation.OperateLog;
import io.github.atengk.boot.web.ratelimit.annotation.LimitType;
import io.github.atengk.boot.web.ratelimit.annotation.RateLimiter;
import io.github.atengk.solid.ext.file.enums.ExtFileResultCode;
import io.github.atengk.solid.ext.file.request.FileUploadAbortRequest;
import io.github.atengk.solid.ext.file.request.FileUploadConfirmRequest;
import io.github.atengk.solid.ext.file.request.FileUploadInitRequest;
import io.github.atengk.solid.ext.file.service.ExtFileUploadService;
import io.github.atengk.solid.ext.file.vo.ExtFileVO;
import io.github.atengk.solid.ext.file.vo.FileUploadInitVO;
import io.github.atengk.solid.ext.file.vo.FileUploadPartVO;
import io.github.atengk.solid.ext.file.vo.FileUploadSessionVO;
import io.github.atengk.boot.core.exception.BusinessException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.http.MediaType;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.io.IOException;

/**
 * 附件三态上传协议控制器（初始化、原始二进制流代理分片、四步安全闸确认与主动取消）。
 *
 * @author Ateng
 * @since 2026-12-04
 */
@RestController
@RequestMapping("/admin/ext/file/upload")
@RequiredArgsConstructor
@ConditionalOnProperty(prefix = "ateng.solid.ext.file", name = "enabled", havingValue = "true")
public class ExtFileUploadController {

    private final ExtFileUploadService extFileUploadService;

    /**
     * 初始化文件上传会话并裁决传输协议（单文件直传 / 分片直传 / 服务端代理）。
     *
     * @param request 初始化声明参数
     * @return 会话令牌与直传/代理调度信息
     */
    @SaCheckPermission("ext:file:upload")
    @RateLimiter(limitType = LimitType.USER, key = "'ext:file:upload:init'", count = 60, time = 60)
    @PostMapping("/init")
    public Result<FileUploadInitVO> init(@Valid @RequestBody FileUploadInitRequest request) {
        return Result.success(extFileUploadService.initUpload(request));
    }

    /**
     * 查询断点续传上传会话状态，并在不延长原会话 TTL 前提下续签剩余未传分片或单片预签名链接。
     *
     * @param uploadToken 上传会话令牌
     * @return 断点续传会话视图
     */
    @SaCheckPermission("ext:file:upload")
    @GetMapping("/session/{uploadToken}")
    public Result<FileUploadSessionVO> session(@PathVariable String uploadToken) {
        return Result.success(extFileUploadService.getUploadSession(uploadToken));
    }

    /**
     * 服务端原始二进制流单片/分片代理上传端点（严禁标注 {@code @OperateLog} 避免代理日志风暴）。
     *
     * @param uploadToken 上传会话令牌
     * @param partNumber  1-based 分片序号
     * @param request     原始 HTTP 请求
     * @return 分片上传回执
     */
    @SaCheckPermission("ext:file:upload")
    @PutMapping(
            value = "/proxy/{uploadToken}/{partNumber}",
            consumes = MediaType.APPLICATION_OCTET_STREAM_VALUE
    )
    public Result<FileUploadPartVO> proxyPart(
            @PathVariable String uploadToken,
            @PathVariable int partNumber,
            HttpServletRequest request
    ) {
        try {
            return Result.success(extFileUploadService.uploadProxyPart(
                    uploadToken,
                    partNumber,
                    request.getContentLengthLong(),
                    request.getInputStream()
            ));
        } catch (IOException ex) {
            throw new BusinessException(ExtFileResultCode.UPLOAD_PART_INVALID, "读取二进制上传请求流失败", ex);
        }
    }

    /**
     * 确认上传完成并执行四步 Fail-Closed 安全闸校验与入库。
     *
     * @param request 上传确认请求
     * @return 已归档的不可变附件档案视图
     */
    @SaCheckPermission("ext:file:upload")
    @RateLimiter(limitType = LimitType.USER, key = "'ext:file:upload:confirm'", count = 60, time = 60)
    @OperateLog(module = "文件管理", type = OperateTypeEnum.INSERT, description = "上传确认文件")
    @PostMapping("/confirm")
    public Result<ExtFileVO> confirm(@Valid @RequestBody FileUploadConfirmRequest request) {
        return Result.success(extFileUploadService.confirmUpload(request));
    }

    /**
     * 主动中止进行中的上传会话并清理存储残留。
     *
     * @param request 中止上传请求
     * @return 空成功响应
     */
    @SaCheckPermission("ext:file:upload")
    @PostMapping("/abort")
    public Result<Void> abort(@Valid @RequestBody FileUploadAbortRequest request) {
        extFileUploadService.abortUpload(request);
        return Result.success();
    }
}
