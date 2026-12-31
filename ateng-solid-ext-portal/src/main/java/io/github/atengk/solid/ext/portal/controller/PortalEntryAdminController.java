package io.github.atengk.solid.ext.portal.controller;

import cn.dev33.satoken.annotation.SaCheckPermission;
import io.github.atengk.boot.core.audit.OperateTypeEnum;
import io.github.atengk.boot.core.model.PageResult;
import io.github.atengk.boot.core.model.Result;
import io.github.atengk.boot.web.annotation.OperateLog;
import io.github.atengk.boot.web.xss.annotation.XssIgnore;
import io.github.atengk.solid.ext.portal.request.PortalEntryPublishRequest;
import io.github.atengk.solid.ext.portal.request.PortalEntrySaveRequest;
import io.github.atengk.solid.ext.portal.service.PortalEntryAdminService;
import io.github.atengk.solid.ext.portal.vo.PortalEntryAdminVO;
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

import java.time.LocalDateTime;
import java.util.List;

/**
 * 门户统一内容管理端控制器（承接 {@code PAGE}/{@code PRODUCT}/{@code CASE}/{@code NEWS}/{@code NOTICE}，受 {@code ext:portal:entry:*} 独立权限组门控）。
 *
 * @author Ateng
 * @since 2026-12-31
 */
@RestController
@RequestMapping("/admin/ext/portal/entries")
@RequiredArgsConstructor
@ConditionalOnProperty(prefix = "ateng.solid.ext.portal", name = "enabled", havingValue = "true")
public class PortalEntryAdminController {

    private final PortalEntryAdminService entryAdminService;

    /**
     * 分页查询门户内容列表（不含帮助文档 {@code DOC}）。
     *
     * @param entryType  可选内容类型
     * @param categoryId 可选分类主键
     * @param status     可选状态
     * @param featured   可选是否精选（1是 0否）
     * @param pinned     可选是否置顶（1是 0否）
     * @param keyword    可选标题或 Slug 关键词
     * @param current    当前页码
     * @param size       每页条数
     * @return 分页内容列表
     */
    @SaCheckPermission("ext:portal:entry:list")
    @GetMapping("/page")
    public Result<PageResult<PortalEntryAdminVO>> pageEntries(
            @RequestParam(value = "entryType", required = false) String entryType,
            @RequestParam(value = "categoryId", required = false) Long categoryId,
            @RequestParam(value = "status", required = false) String status,
            @RequestParam(value = "featured", required = false) Integer featured,
            @RequestParam(value = "pinned", required = false) Integer pinned,
            @RequestParam(value = "keyword", required = false) String keyword,
            @RequestParam(value = "current", defaultValue = "1") long current,
            @RequestParam(value = "size", defaultValue = "10") long size
    ) {
        return Result.success(entryAdminService.pageGeneralEntries(
                entryType, categoryId, status, featured, pinned, keyword, current, size
        ));
    }

    /**
     * 查询单条门户内容完整详情（含多语种纯 Markdown 正文与双层扩展 JSON）。
     *
     * @param id 内容主键
     * @return 内容详情
     */
    @SaCheckPermission("ext:portal:entry:list")
    @GetMapping("/{id}")
    public Result<PortalEntryAdminVO> getEntry(@PathVariable Long id) {
        return Result.success(entryAdminService.getEntryDetail(id, false));
    }

    /**
     * 新增门户内容条目（绕过全局纯文本 XSS 过滤，确保纯 Markdown 代码块与尖括号原样无损）。
     *
     * @param request 内容保存参数
     * @return 新增后的内容详情
     */
    @XssIgnore
    @SaCheckPermission("ext:portal:entry:create")
    @OperateLog(module = "门户管理", type = OperateTypeEnum.INSERT, description = "新增门户内容条目")
    @PostMapping
    public Result<PortalEntryAdminVO> createEntry(@Valid @RequestBody PortalEntrySaveRequest request) {
        return Result.success(entryAdminService.createEntry(request, false));
    }

    /**
     * 更新既有门户内容条目（已发布条目编辑保存即时生效并刷新站点版本号）。
     *
     * @param id      内容主键
     * @param request 内容保存参数
     * @return 更新后的内容详情
     */
    @XssIgnore
    @SaCheckPermission("ext:portal:entry:update")
    @OperateLog(module = "门户管理", type = OperateTypeEnum.UPDATE, description = "更新门户内容条目")
    @PutMapping("/{id}")
    public Result<PortalEntryAdminVO> updateEntry(
            @PathVariable Long id,
            @Valid @RequestBody PortalEntrySaveRequest request
    ) {
        return Result.success(entryAdminService.updateEntry(id, request, false));
    }

    /**
     * 立即发布或设置定时发布门户内容条目。
     *
     * @param id      内容主键
     * @param request 可选定时发布参数（为空立即发布）
     * @return 发布后的内容详情
     */
    @SaCheckPermission("ext:portal:entry:publish")
    @OperateLog(module = "门户管理", type = OperateTypeEnum.UPDATE, description = "发布或定时发布门户内容")
    @PutMapping("/{id}/publish")
    public Result<PortalEntryAdminVO> publishEntry(
            @PathVariable Long id,
            @RequestBody(required = false) PortalEntryPublishRequest request
    ) {
        LocalDateTime publishTime = request != null ? request.getPublishTime() : null;
        return Result.success(entryAdminService.publishEntry(id, publishTime, false));
    }

    /**
     * 下线门户内容条目。
     *
     * @param id 内容主键
     * @return 下线后的内容详情
     */
    @SaCheckPermission("ext:portal:entry:publish")
    @OperateLog(module = "门户管理", type = OperateTypeEnum.UPDATE, description = "下线门户内容条目")
    @PutMapping("/{id}/offline")
    public Result<PortalEntryAdminVO> offlineEntry(@PathVariable Long id) {
        return Result.success(entryAdminService.offlineEntry(id, false));
    }

    /**
     * 批量删除门户内容条目（支持逗号分隔多主键）。
     *
     * @param ids 主键列表
     * @return 空成功响应
     */
    @SaCheckPermission("ext:portal:entry:delete")
    @OperateLog(module = "门户管理", type = OperateTypeEnum.DELETE, description = "删除门户内容条目")
    @DeleteMapping("/{ids}")
    public Result<Void> deleteEntries(@PathVariable List<Long> ids) {
        entryAdminService.deleteEntries(ids, false);
        return Result.success();
    }
}
