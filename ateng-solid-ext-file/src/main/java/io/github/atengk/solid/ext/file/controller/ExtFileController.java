package io.github.atengk.solid.ext.file.controller;

import cn.dev33.satoken.annotation.SaCheckPermission;
import io.github.atengk.boot.core.audit.OperateTypeEnum;
import io.github.atengk.boot.core.model.PageResult;
import io.github.atengk.boot.core.model.Result;
import io.github.atengk.boot.web.annotation.OperateLog;
import io.github.atengk.solid.ext.file.request.FilePageQueryRequest;
import io.github.atengk.solid.ext.file.service.ExtFileService;
import io.github.atengk.solid.ext.file.vo.ExtFileVO;
import io.github.atengk.solid.ext.file.vo.FileAccessUrlVO;
import io.github.atengk.solid.ext.file.vo.FileTextPreviewVO;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * 文件与附件不可变台账管理控制器（路由前缀：{@code /admin/ext/file}），
 * 仅在 {@code ateng.solid.ext.file.enabled=true} 时装配，严禁提供编辑或访问级别切换接口。
 *
 * @author Ateng
 * @since 2026-12-04
 */
@RestController
@RequestMapping("/admin/ext/file")
@RequiredArgsConstructor
@ConditionalOnProperty(prefix = "ateng.solid.ext.file", name = "enabled", havingValue = "true")
public class ExtFileController {

    private final ExtFileService extFileService;

    /**
     * 分页查询当前工作租户下的附件台账。
     *
     * @param query 分页与筛选参数
     * @return 附件台账分页结果
     */
    @SaCheckPermission("ext:file:list")
    @GetMapping("/page")
    public Result<PageResult<ExtFileVO>> page(@Valid FilePageQueryRequest query) {
        return Result.success(extFileService.pageFiles(query));
    }

    /**
     * 查询单条附件台账详情。
     *
     * @param id 附件主键
     * @return 附件详情视图
     */
    @SaCheckPermission("ext:file:list")
    @GetMapping("/{id}")
    public Result<ExtFileVO> detail(@PathVariable Long id) {
        return Result.success(extFileService.getFileDetail(id));
    }

    /**
     * 签发指定附件的访问或下载链接。
     *
     * @param id          附件主键
     * @param disposition 内容处置方式（默认 {@code attachment}，可选 {@code inline}）
     * @return 包含链接与有效期类型的访问地址响应
     */
    @SaCheckPermission("ext:file:download")
    @GetMapping("/{id}/access-url")
    public Result<FileAccessUrlVO> accessUrl(
            @PathVariable Long id,
            @RequestParam(value = "disposition", required = false) String disposition
    ) {
        return Result.success(extFileService.getAccessUrl(id, disposition));
    }

    /**
     * 安全读取受控纯文本附件内容用于在线预览（统一受 {@code ext:file:download} 权限保护）。
     *
     * @param id 附件主键
     * @return UTF-8 纯文本内容响应
     */
    @SaCheckPermission("ext:file:download")
    @GetMapping("/{id}/text-preview")
    public Result<FileTextPreviewVO> textPreview(@PathVariable Long id) {
        return Result.success(extFileService.previewText(id));
    }

    /**
     * 批量删除指定附件台账记录，并在事务提交后异步清理底层对象存储实体。
     *
     * @param ids 逗号分隔的附件主键串
     * @return 空成功响应
     */
    @SaCheckPermission("ext:file:delete")
    @OperateLog(module = "文件管理", type = OperateTypeEnum.DELETE, description = "删除文件")
    @DeleteMapping("/{ids}")
    public Result<Void> delete(@PathVariable String ids) {
        extFileService.deleteFiles(ids);
        return Result.success();
    }
}
