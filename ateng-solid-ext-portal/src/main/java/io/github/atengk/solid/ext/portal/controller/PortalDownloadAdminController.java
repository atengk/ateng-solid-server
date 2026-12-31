package io.github.atengk.solid.ext.portal.controller;

import cn.dev33.satoken.annotation.SaCheckPermission;
import cn.dev33.satoken.annotation.SaMode;
import io.github.atengk.boot.core.audit.OperateTypeEnum;
import io.github.atengk.boot.core.exception.BusinessException;
import io.github.atengk.boot.core.model.PageResult;
import io.github.atengk.boot.core.model.Result;
import io.github.atengk.boot.web.annotation.OperateLog;
import io.github.atengk.boot.web.xss.annotation.XssIgnore;
import io.github.atengk.solid.ext.portal.enums.ExtPortalResultCode;
import io.github.atengk.solid.ext.portal.request.PortalDownloadSaveRequest;
import io.github.atengk.solid.ext.portal.request.PortalDownloadStatusRequest;
import io.github.atengk.solid.ext.portal.service.PortalDownloadAdminService;
import io.github.atengk.solid.ext.portal.vo.PortalDownloadAdminVO;
import io.github.atengk.solid.ext.portal.vo.PortalDownloadUploadVO;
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
import java.io.InputStream;
import java.util.List;

/**
 * 门户公开资料管理端控制器（路由前缀：{@code /admin/ext/portal/downloads}，承载 50MB 原始二进制流直传与台账治理）。
 *
 * @author Ateng
 * @since 2026-12-31
 */
@RestController
@RequestMapping("/admin/ext/portal/downloads")
@RequiredArgsConstructor
@ConditionalOnProperty(prefix = "ateng.solid.ext.portal", name = "enabled", havingValue = "true")
public class PortalDownloadAdminController {

    private final PortalDownloadAdminService downloadAdminService;

    /**
     * 50MB 公开资料原始二进制流直传端点（{@code application/octet-stream}，严守全局 5MB Multipart 红线不放大）。
     *
     * @param fileName 原始文件名（含允许的白名单扩展名：{@code pdf}/{@code docx}/{@code xlsx}/{@code pptx}/{@code zip}）
     * @param request  当前 HTTP 请求（仅在 Web 边界获取原始输入流与内容长度）
     * @return 上传结果（相对对象键、规范文件名、大小与预览下载地址）
     */
    @SaCheckPermission(value = {"ext:portal:download:create", "ext:portal:download:update"}, mode = SaMode.OR)
    @OperateLog(module = "门户管理", type = OperateTypeEnum.INSERT, description = "流式上传门户公开资料", saveParams = false, saveResult = false)
    @PutMapping(value = "/upload", consumes = MediaType.APPLICATION_OCTET_STREAM_VALUE)
    public Result<PortalDownloadUploadVO> uploadDownload(
            @RequestParam("fileName") String fileName,
            HttpServletRequest request
    ) {
        long contentLength = request.getContentLengthLong();
        try (InputStream rawStream = request.getInputStream()) {
            return Result.success(downloadAdminService.uploadDownloadStream(fileName, rawStream, contentLength));
        } catch (IOException ex) {
            throw new BusinessException(ExtPortalResultCode.PORTAL_MEDIA_TYPE_NOT_ALLOWED, "读取上传资料原始二进制流失败");
        }
    }

    /**
     * 分页查询门户公开资料台账。
     *
     * @param categoryId 可选分类主键
     * @param status     可选状态（1已发布 0下线）
     * @param keyword    可选标题或文件名关键词
     * @param current    当前页码
     * @param size       每页条数
     * @return 分页资料列表
     */
    @SaCheckPermission("ext:portal:download:list")
    @GetMapping("/page")
    public Result<PageResult<PortalDownloadAdminVO>> pageDownloads(
            @RequestParam(value = "categoryId", required = false) Long categoryId,
            @RequestParam(value = "status", required = false) Integer status,
            @RequestParam(value = "keyword", required = false) String keyword,
            @RequestParam(value = "current", defaultValue = "1") long current,
            @RequestParam(value = "size", defaultValue = "10") long size
    ) {
        return Result.success(downloadAdminService.pageDownloads(categoryId, status, keyword, current, size));
    }

    /**
     * 查询单条公开资料台账详情。
     *
     * @param id 资料主键
     * @return 资料详情
     */
    @SaCheckPermission("ext:portal:download:list")
    @GetMapping("/{id}")
    public Result<PortalDownloadAdminVO> getDownload(@PathVariable Long id) {
        return Result.success(downloadAdminService.getDownloadDetail(id));
    }

    /**
     * 新增公开资料台账。
     *
     * @param request 资料保存参数
     * @return 新增后的资料视图
     */
    @XssIgnore
    @SaCheckPermission("ext:portal:download:create")
    @OperateLog(module = "门户管理", type = OperateTypeEnum.INSERT, description = "新增门户公开资料台账")
    @PostMapping
    public Result<PortalDownloadAdminVO> createDownload(@Valid @RequestBody PortalDownloadSaveRequest request) {
        return Result.success(downloadAdminService.createDownload(request));
    }

    /**
     * 更新公开资料台账（替换文件后事务提交异步清理本租户无引用旧物理对象）。
     *
     * @param id      资料主键
     * @param request 资料保存参数
     * @return 更新后的资料视图
     */
    @XssIgnore
    @SaCheckPermission("ext:portal:download:update")
    @OperateLog(module = "门户管理", type = OperateTypeEnum.UPDATE, description = "更新门户公开资料台账")
    @PutMapping("/{id}")
    public Result<PortalDownloadAdminVO> updateDownload(
            @PathVariable Long id,
            @Valid @RequestBody PortalDownloadSaveRequest request
    ) {
        return Result.success(downloadAdminService.updateDownload(id, request));
    }

    /**
     * 切换公开资料上下线状态（1已发布 0下线）。
     *
     * @param id      资料主键
     * @param request 状态参数
     * @return 更新后的资料视图
     */
    @SaCheckPermission("ext:portal:download:update")
    @OperateLog(module = "门户管理", type = OperateTypeEnum.UPDATE, description = "切换门户公开资料状态")
    @PutMapping("/{id}/status")
    public Result<PortalDownloadAdminVO> updateDownloadStatus(
            @PathVariable Long id,
            @Valid @RequestBody PortalDownloadStatusRequest request
    ) {
        return Result.success(downloadAdminService.updateDownloadStatus(id, request.getStatus()));
    }

    /**
     * 批量删除公开资料台账（事务提交后异步回收不再被引用的物理对象）。
     *
     * @param ids 待删除资料主键列表
     * @return 空成功响应
     */
    @SaCheckPermission("ext:portal:download:delete")
    @OperateLog(module = "门户管理", type = OperateTypeEnum.DELETE, description = "删除门户公开资料台账")
    @DeleteMapping("/{ids}")
    public Result<Void> deleteDownloads(@PathVariable List<Long> ids) {
        downloadAdminService.deleteDownloads(ids);
        return Result.success();
    }
}
