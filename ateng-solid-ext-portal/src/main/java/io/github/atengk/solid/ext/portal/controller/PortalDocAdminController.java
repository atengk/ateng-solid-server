package io.github.atengk.solid.ext.portal.controller;

import cn.dev33.satoken.annotation.SaCheckPermission;
import io.github.atengk.boot.core.audit.OperateTypeEnum;
import io.github.atengk.boot.core.model.Result;
import io.github.atengk.boot.web.annotation.OperateLog;
import io.github.atengk.boot.web.xss.annotation.XssIgnore;
import io.github.atengk.solid.ext.portal.request.PortalEntryPublishRequest;
import io.github.atengk.solid.ext.portal.request.PortalEntrySaveRequest;
import io.github.atengk.solid.ext.portal.service.PortalEntryAdminService;
import io.github.atengk.solid.ext.portal.vo.PortalDocTreeNodeVO;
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
import org.springframework.web.bind.annotation.RestController;

import java.time.LocalDateTime;
import java.util.List;

/**
 * 门户帮助文档独立权限边界管理端控制器（固定 {@code entryType = DOC}，严格受 {@code ext:portal:doc:*} 权限组门控）。
 *
 * @author Ateng
 * @since 2026-12-31
 */
@RestController
@RequestMapping("/admin/ext/portal/docs")
@RequiredArgsConstructor
@ConditionalOnProperty(prefix = "ateng.solid.ext.portal", name = "enabled", havingValue = "true")
public class PortalDocAdminController {

    private final PortalEntryAdminService entryAdminService;

    /**
     * 查询管理端多级帮助文档目录树与各目录下的全状态文档列表。
     *
     * @return 文档目录树
     */
    @SaCheckPermission("ext:portal:doc:list")
    @GetMapping("/tree")
    public Result<List<PortalDocTreeNodeVO>> getDocTree() {
        return Result.success(entryAdminService.getDocAdminTree());
    }

    /**
     * 查询单篇帮助文档完整详情。
     *
     * @param id 文档主键
     * @return 文档详情
     */
    @SaCheckPermission("ext:portal:doc:list")
    @GetMapping("/{id}")
    public Result<PortalEntryAdminVO> getDoc(@PathVariable Long id) {
        return Result.success(entryAdminService.getEntryDetail(id, true));
    }

    /**
     * 新增帮助文档（固定 {@code DOC}，绕过纯文本 XSS 过滤保护纯 Markdown 代码块）。
     *
     * @param request 文档保存参数
     * @return 新增后的文档详情
     */
    @XssIgnore
    @SaCheckPermission("ext:portal:doc:create")
    @OperateLog(module = "门户管理", type = OperateTypeEnum.INSERT, description = "新增门户帮助文档")
    @PostMapping
    public Result<PortalEntryAdminVO> createDoc(@Valid @RequestBody PortalEntrySaveRequest request) {
        return Result.success(entryAdminService.createEntry(request, true));
    }

    /**
     * 更新既有帮助文档。
     *
     * @param id      文档主键
     * @param request 文档保存参数
     * @return 更新后的文档详情
     */
    @XssIgnore
    @SaCheckPermission("ext:portal:doc:update")
    @OperateLog(module = "门户管理", type = OperateTypeEnum.UPDATE, description = "更新门户帮助文档")
    @PutMapping("/{id}")
    public Result<PortalEntryAdminVO> updateDoc(
            @PathVariable Long id,
            @Valid @RequestBody PortalEntrySaveRequest request
    ) {
        return Result.success(entryAdminService.updateEntry(id, request, true));
    }

    /**
     * 立即发布或定时发布帮助文档。
     *
     * @param id      文档主键
     * @param request 可选定时发布参数
     * @return 发布后的文档详情
     */
    @SaCheckPermission("ext:portal:doc:publish")
    @OperateLog(module = "门户管理", type = OperateTypeEnum.UPDATE, description = "发布或定时发布门户帮助文档")
    @PutMapping("/{id}/publish")
    public Result<PortalEntryAdminVO> publishDoc(
            @PathVariable Long id,
            @RequestBody(required = false) PortalEntryPublishRequest request
    ) {
        LocalDateTime publishTime = request != null ? request.getPublishTime() : null;
        return Result.success(entryAdminService.publishEntry(id, publishTime, true));
    }

    /**
     * 下线帮助文档。
     *
     * @param id 文档主键
     * @return 下线后的文档详情
     */
    @SaCheckPermission("ext:portal:doc:publish")
    @OperateLog(module = "门户管理", type = OperateTypeEnum.UPDATE, description = "下线门户帮助文档")
    @PutMapping("/{id}/offline")
    public Result<PortalEntryAdminVO> offlineDoc(@PathVariable Long id) {
        return Result.success(entryAdminService.offlineEntry(id, true));
    }

    /**
     * 删除帮助文档。
     *
     * @param id 文档主键
     * @return 空成功响应
     */
    @SaCheckPermission("ext:portal:doc:delete")
    @OperateLog(module = "门户管理", type = OperateTypeEnum.DELETE, description = "删除门户帮助文档")
    @DeleteMapping("/{id}")
    public Result<Void> deleteDoc(@PathVariable Long id) {
        entryAdminService.deleteEntries(List.of(id), true);
        return Result.success();
    }
}
