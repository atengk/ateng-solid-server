package io.github.atengk.solid.ext.portal.controller;

import cn.dev33.satoken.annotation.SaCheckPermission;
import cn.dev33.satoken.annotation.SaMode;
import io.github.atengk.boot.core.audit.OperateTypeEnum;
import io.github.atengk.boot.core.model.Result;
import io.github.atengk.boot.web.annotation.OperateLog;
import io.github.atengk.boot.web.xss.annotation.XssIgnore;
import io.github.atengk.solid.ext.portal.request.PortalBlockEnabledRequest;
import io.github.atengk.solid.ext.portal.request.PortalBlockPublishRequest;
import io.github.atengk.solid.ext.portal.request.PortalBlockReorderRequest;
import io.github.atengk.solid.ext.portal.request.PortalBlockSaveRequest;
import io.github.atengk.solid.ext.portal.request.PortalPreviewTokenCreateRequest;
import io.github.atengk.solid.ext.portal.service.PortalBlockAdminService;
import io.github.atengk.solid.ext.portal.vo.PortalBlockAdminVO;
import io.github.atengk.solid.ext.portal.vo.PortalPreviewTokenVO;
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
 * 门户 10 类受控首页结构化区块编排与 10 分钟只读草稿预览令牌签发管理端控制器（路由前缀：{@code /admin/ext/portal}）。
 *
 * @author Ateng
 * @since 2026-12-31
 */
@RestController
@RequestMapping("/admin/ext/portal")
@RequiredArgsConstructor
@ConditionalOnProperty(prefix = "ateng.solid.ext.portal", name = "enabled", havingValue = "true")
public class PortalBlockAdminController {

    private final PortalBlockAdminService blockAdminService;

    /**
     * 查询当前站点首页区块列表（按排序号升序）。
     *
     * @param pageKey   可选页面标识（默认 {@code HOME}）
     * @param status    可选发布状态筛选
     * @param blockType 可选区块类型筛选
     * @return 区块列表
     */
    @SaCheckPermission("ext:portal:block:list")
    @GetMapping("/blocks")
    public Result<List<PortalBlockAdminVO>> listBlocks(
            @RequestParam(value = "pageKey", required = false) String pageKey,
            @RequestParam(value = "status", required = false) String status,
            @RequestParam(value = "blockType", required = false) String blockType
    ) {
        return Result.success(blockAdminService.listBlocks(pageKey, status, blockType));
    }

    /**
     * 查询单条首页区块完整详情（含多语种译文）。
     *
     * @param id 区块主键
     * @return 区块详情
     */
    @SaCheckPermission("ext:portal:block:list")
    @GetMapping("/blocks/{id}")
    public Result<PortalBlockAdminVO> getBlock(@PathVariable Long id) {
        return Result.success(blockAdminService.getBlockDetail(id));
    }

    /**
     * 新增受控首页结构化区块（绕过纯文本 XSS 过滤，由服务端 10 类 Schema 校验器与 URL 白名单守卫）。
     *
     * @param request 区块保存参数
     * @return 新增后的区块详情
     */
    @XssIgnore
    @SaCheckPermission("ext:portal:block:create")
    @OperateLog(module = "门户管理", type = OperateTypeEnum.INSERT, description = "新增门户首页区块")
    @PostMapping("/blocks")
    public Result<PortalBlockAdminVO> createBlock(@Valid @RequestBody PortalBlockSaveRequest request) {
        return Result.success(blockAdminService.createBlock(request));
    }

    /**
     * 更新既有首页结构化区块配置与多语内容。
     *
     * @param id      区块主键
     * @param request 区块保存参数
     * @return 更新后的区块详情
     */
    @XssIgnore
    @SaCheckPermission("ext:portal:block:update")
    @OperateLog(module = "门户管理", type = OperateTypeEnum.UPDATE, description = "更新门户首页区块")
    @PutMapping("/blocks/{id}")
    public Result<PortalBlockAdminVO> updateBlock(
            @PathVariable Long id,
            @Valid @RequestBody PortalBlockSaveRequest request
    ) {
        return Result.success(blockAdminService.updateBlock(id, request));
    }

    /**
     * 发布或撤回首页区块（默认发布为 {@code PUBLISHED}）。
     *
     * @param id      区块主键
     * @param request 可选目标状态参数
     * @return 更新后的区块详情
     */
    @SaCheckPermission("ext:portal:block:publish")
    @OperateLog(module = "门户管理", type = OperateTypeEnum.UPDATE, description = "发布或撤回门户首页区块")
    @PutMapping("/blocks/{id}/publish")
    public Result<PortalBlockAdminVO> publishBlock(
            @PathVariable Long id,
            @RequestBody(required = false) PortalBlockPublishRequest request
    ) {
        String targetStatus = request != null ? request.getStatus() : null;
        return Result.success(blockAdminService.publishBlock(id, targetStatus));
    }

    /**
     * 切换首页区块显隐开关（1启用 0隐藏）。
     *
     * @param id      区块主键
     * @param request 显隐参数
     * @return 更新后的区块详情
     */
    @SaCheckPermission("ext:portal:block:update")
    @OperateLog(module = "门户管理", type = OperateTypeEnum.UPDATE, description = "切换门户首页区块显隐状态")
    @PutMapping("/blocks/{id}/enabled")
    public Result<PortalBlockAdminVO> updateBlockEnabled(
            @PathVariable Long id,
            @Valid @RequestBody PortalBlockEnabledRequest request
    ) {
        return Result.success(blockAdminService.updateBlockEnabled(id, request.getEnabled()));
    }

    /**
     * 批量调整首页区块排序。
     *
     * @param request 批量排序参数
     * @return 空成功响应
     */
    @SaCheckPermission("ext:portal:block:update")
    @OperateLog(module = "门户管理", type = OperateTypeEnum.UPDATE, description = "批量排序门户首页区块")
    @PutMapping("/blocks/reorder")
    public Result<Void> reorderBlocks(@Valid @RequestBody PortalBlockReorderRequest request) {
        blockAdminService.reorderBlocks(request);
        return Result.success();
    }

    /**
     * 物理删除首页区块（同步物理清理多语从表并刷新站点缓存版本）。
     *
     * @param id 区块主键
     * @return 空成功响应
     */
    @SaCheckPermission("ext:portal:block:delete")
    @OperateLog(module = "门户管理", type = OperateTypeEnum.DELETE, description = "删除门户首页区块")
    @DeleteMapping("/blocks/{id}")
    public Result<Void> deleteBlock(@PathVariable Long id) {
        blockAdminService.deleteBlock(id);
        return Result.success();
    }

    /**
     * 签发 10 分钟可重复刷新的高熵只读草稿预览令牌（{@code ptk_}，支持首页整页与单条内容/文档）。
     *
     * @param request 签发参数
     * @return 预览令牌及建议预览路径
     */
    @SaCheckPermission(value = {
            "ext:portal:preview:create",
            "ext:portal:block:update",
            "ext:portal:entry:update",
            "ext:portal:doc:update"
    }, mode = SaMode.OR)
    @OperateLog(module = "门户管理", type = OperateTypeEnum.INSERT, description = "签发门户草稿预览令牌")
    @PostMapping("/preview-token")
    public Result<PortalPreviewTokenVO> createPreviewToken(@Valid @RequestBody PortalPreviewTokenCreateRequest request) {
        return Result.success(blockAdminService.createPreviewToken(request));
    }
}
