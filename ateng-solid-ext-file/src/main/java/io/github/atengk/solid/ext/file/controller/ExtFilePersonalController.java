package io.github.atengk.solid.ext.file.controller;

import cn.dev33.satoken.annotation.SaCheckLogin;
import io.github.atengk.boot.core.audit.OperateTypeEnum;
import io.github.atengk.boot.core.exception.BusinessException;
import io.github.atengk.boot.core.model.PageResult;
import io.github.atengk.boot.core.model.Result;
import io.github.atengk.boot.web.annotation.OperateLog;
import io.github.atengk.boot.web.ratelimit.annotation.LimitType;
import io.github.atengk.boot.web.ratelimit.annotation.RateLimiter;
import io.github.atengk.solid.ext.file.enums.ExtFileResultCode;
import io.github.atengk.solid.ext.file.request.FilePageQueryRequest;
import io.github.atengk.solid.ext.file.request.FileUploadAbortRequest;
import io.github.atengk.solid.ext.file.request.FileUploadConfirmRequest;
import io.github.atengk.solid.ext.file.request.FileUploadInitRequest;
import io.github.atengk.solid.ext.file.service.ExtFileService;
import io.github.atengk.solid.ext.file.service.ExtFileUploadService;
import io.github.atengk.solid.ext.file.vo.ExtFileVO;
import io.github.atengk.solid.ext.file.vo.FileAccessUrlVO;
import io.github.atengk.solid.ext.file.vo.FileUploadInitVO;
import io.github.atengk.solid.ext.file.vo.FileUploadPartVO;
import io.github.atengk.solid.ext.file.vo.FileUploadSessionVO;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.http.MediaType;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.io.IOException;

/**
 * 员工个人快传空间控制器（路由前缀：{@code /admin/ext/file/my}）。
 * <p>
 * 仅要求管理端登录态（{@code @SaCheckLogin}，零后台管理权限门槛），全部读写操作强锁定归属租户 {@code ownerTenantId}
 * 与当前登录人，且删除动作严格仅允许自删个人快传（{@code PERSONAL_DROP}）文件。
 * </p>
 *
 * @author Ateng
 * @since 2026-12-30
 */
@SaCheckLogin
@RestController
@RequestMapping("/admin/ext/file/my")
@RequiredArgsConstructor
@ConditionalOnProperty(prefix = "ateng.solid.ext.file", name = "enabled", havingValue = "true")
public class ExtFilePersonalController {

    private final ExtFileService extFileService;
    private final ExtFileUploadService extFileUploadService;

    /**
     * 分页查询本人在个人空间上传的文件（默认筛选 {@code PERSONAL_DROP}）。
     *
     * @param query 分页与筛选参数
     * @return 个人文件分页结果
     */
    @GetMapping("/page")
    public Result<PageResult<ExtFileVO>> page(@Valid FilePageQueryRequest query) {
        return Result.success(extFileService.pageMyFiles(query));
    }

    /**
     * 签发本人上传文件的访问或下载链接。
     *
     * @param id          附件主键
     * @param disposition 内容处置方式（默认 {@code attachment}，可选 {@code inline}）
     * @return 访问地址响应
     */
    @GetMapping("/{id}/access-url")
    public Result<FileAccessUrlVO> accessUrl(
            @PathVariable Long id,
            @RequestParam(value = "disposition", required = false) String disposition
    ) {
        return Result.success(extFileService.getMyAccessUrl(id, disposition));
    }

    /**
     * 批量删除本人上传的 {@code PERSONAL_DROP} 个人快传文件（禁止删他人文件或后台台账文件）。
     *
     * @param ids 逗号分隔的附件主键串
     * @return 空成功响应
     */
    @OperateLog(module = "个人快传", type = OperateTypeEnum.DELETE, description = "删除个人快传文件")
    @DeleteMapping("/{ids}")
    public Result<Void> delete(@PathVariable String ids) {
        extFileService.deleteMyFiles(ids);
        return Result.success();
    }

    /**
     * 初始化个人快传上传会话（支持本人/公开作用域受控复制秒传）。
     *
     * @param request 上传初始化声明参数
     * @return 会话令牌、上传协议或秒传一步结果
     */
    @RateLimiter(limitType = LimitType.USER, key = "'ext:file:my:upload:init'", count = 60, time = 60)
    @PostMapping("/upload/init")
    public Result<FileUploadInitVO> initUpload(@Valid @RequestBody FileUploadInitRequest request) {
        return Result.success(extFileUploadService.initPersonalUpload(request));
    }

    /**
     * 个人空间原始二进制流代理分片上传端点（不标注 {@code @OperateLog} 避免分片日志风暴）。
     *
     * @param uploadToken 上传会话令牌
     * @param partNumber  1-based 分片序号
     * @param request     原始 HTTP 请求
     * @return 分片上传回执
     */
    @PutMapping(
            value = "/upload/proxy/{uploadToken}/{partNumber}",
            consumes = MediaType.APPLICATION_OCTET_STREAM_VALUE
    )
    public Result<FileUploadPartVO> proxyPart(
            @PathVariable String uploadToken,
            @PathVariable int partNumber,
            HttpServletRequest request
    ) {
        try {
            return Result.success(extFileUploadService.uploadPersonalProxyPart(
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
     * 查询个人空间断点续传上传会话并按需续签未传分片预签名链接。
     *
     * @param uploadToken 上传会话令牌
     * @return 断点续传会话视图
     */
    @GetMapping("/upload/session/{uploadToken}")
    public Result<FileUploadSessionVO> session(@PathVariable String uploadToken) {
        return Result.success(extFileUploadService.getPersonalUploadSession(uploadToken));
    }

    /**
     * 确认个人快传上传完成并执行安全闸校验与 SHA-256 验真入库。
     *
     * @param request 上传确认请求
     * @return 已入库的个人附件档案视图
     */
    @RateLimiter(limitType = LimitType.USER, key = "'ext:file:my:upload:confirm'", count = 60, time = 60)
    @OperateLog(module = "个人快传", type = OperateTypeEnum.INSERT, description = "确认个人快传文件")
    @PostMapping("/upload/confirm")
    public Result<ExtFileVO> confirmUpload(@Valid @RequestBody FileUploadConfirmRequest request) {
        return Result.success(extFileUploadService.confirmPersonalUpload(request));
    }

    /**
     * 主动中止个人快传上传会话并清理残留分片或对象。
     *
     * @param request 中止上传请求
     * @return 空成功响应
     */
    @PostMapping("/upload/abort")
    public Result<Void> abortUpload(@Valid @RequestBody FileUploadAbortRequest request) {
        extFileUploadService.abortPersonalUpload(request);
        return Result.success();
    }
}
