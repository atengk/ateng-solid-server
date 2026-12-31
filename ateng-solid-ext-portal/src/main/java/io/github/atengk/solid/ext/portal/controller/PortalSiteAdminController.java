package io.github.atengk.solid.ext.portal.controller;

import cn.dev33.satoken.annotation.SaCheckPermission;
import io.github.atengk.boot.core.audit.OperateTypeEnum;
import io.github.atengk.boot.core.model.Result;
import io.github.atengk.boot.web.annotation.OperateLog;
import io.github.atengk.boot.web.xss.annotation.XssIgnore;
import io.github.atengk.solid.ext.portal.request.PortalDomainCreateRequest;
import io.github.atengk.solid.ext.portal.request.PortalDomainStatusRequest;
import io.github.atengk.solid.ext.portal.request.PortalNavReorderRequest;
import io.github.atengk.solid.ext.portal.request.PortalNavSaveRequest;
import io.github.atengk.solid.ext.portal.request.PortalSiteUpdateRequest;
import io.github.atengk.solid.ext.portal.service.PortalDomainAdminService;
import io.github.atengk.solid.ext.portal.service.PortalNavAdminService;
import io.github.atengk.solid.ext.portal.service.PortalSiteAdminService;
import io.github.atengk.solid.ext.portal.vo.PortalDomainVO;
import io.github.atengk.solid.ext.portal.vo.PortalNavVO;
import io.github.atengk.solid.ext.portal.vo.PortalSiteAdminVO;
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
 * 门户站点配置、独立域名与页头/页脚两级导航树管理端控制器（路由前缀：{@code /admin/ext/portal}）。
 *
 * @author Ateng
 * @since 2026-12-31
 */
@RestController
@RequestMapping("/admin/ext/portal")
@RequiredArgsConstructor
@ConditionalOnProperty(prefix = "ateng.solid.ext.portal", name = "enabled", havingValue = "true")
public class PortalSiteAdminController {

    private final PortalSiteAdminService siteAdminService;
    private final PortalDomainAdminService domainAdminService;
    private final PortalNavAdminService navAdminService;

    /**
     * 获取当前工作租户门户站点完整配置（首次进入自动幂等懒初始化）。
     *
     * @return 站点配置详情
     */
    @SaCheckPermission("ext:portal:site:view")
    @GetMapping("/site")
    public Result<PortalSiteAdminVO> getSite() {
        return Result.success(siteAdminService.getCurrentSite());
    }

    /**
     * 更新当前工作租户门户站点基础品牌、多语种配置、备案与留资触达配置。
     *
     * @param request 站点更新参数
     * @return 更新后的站点详情
     */
    @XssIgnore
    @SaCheckPermission("ext:portal:site:update")
    @OperateLog(module = "门户管理", type = OperateTypeEnum.UPDATE, description = "更新门户站点配置")
    @PutMapping("/site")
    public Result<PortalSiteAdminVO> updateSite(@Valid @RequestBody PortalSiteUpdateRequest request) {
        return Result.success(siteAdminService.updateCurrentSite(request));
    }

    /**
     * 查询当前站点全部独立绑定域名列表。
     *
     * @return 域名列表
     */
    @SaCheckPermission("ext:portal:site:view")
    @GetMapping("/domains")
    public Result<List<PortalDomainVO>> listDomains() {
        return Result.success(domainAdminService.listDomains());
    }

    /**
     * 新增站点独立绑定域名。
     *
     * @param request 新增域名参数
     * @return 新增后的域名视图
     */
    @SaCheckPermission("ext:portal:domain:manage")
    @OperateLog(module = "门户管理", type = OperateTypeEnum.INSERT, description = "绑定门户独立域名")
    @PostMapping("/domains")
    public Result<PortalDomainVO> bindDomain(@Valid @RequestBody PortalDomainCreateRequest request) {
        return Result.success(domainAdminService.bindDomain(request));
    }

    /**
     * 原子切换指定域名为站点权威主域名。
     *
     * @param id 目标域名主键
     * @return 切换后的域名视图
     */
    @SaCheckPermission("ext:portal:domain:manage")
    @OperateLog(module = "门户管理", type = OperateTypeEnum.UPDATE, description = "切换门户权威主域名")
    @PutMapping("/domains/{id}/primary")
    public Result<PortalDomainVO> setPrimaryDomain(@PathVariable Long id) {
        return Result.success(domainAdminService.setPrimaryDomain(id));
    }

    /**
     * 启停指定独立域名。
     *
     * @param id      目标域名主键
     * @param request 状态参数
     * @return 更新后的域名视图
     */
    @SaCheckPermission("ext:portal:domain:manage")
    @OperateLog(module = "门户管理", type = OperateTypeEnum.UPDATE, description = "切换门户域名状态")
    @PutMapping("/domains/{id}/status")
    public Result<PortalDomainVO> updateDomainStatus(
            @PathVariable Long id,
            @Valid @RequestBody PortalDomainStatusRequest request
    ) {
        return Result.success(domainAdminService.updateDomainStatus(id, request.getStatus()));
    }

    /**
     * 物理删除独立域名（站点存在其他已绑域名时禁止直删主域名）。
     *
     * @param id 待删除域名主键
     * @return 空成功响应
     */
    @SaCheckPermission("ext:portal:domain:manage")
    @OperateLog(module = "门户管理", type = OperateTypeEnum.DELETE, description = "解绑门户独立域名")
    @DeleteMapping("/domains/{id}")
    public Result<Void> deleteDomain(@PathVariable Long id) {
        domainAdminService.deleteDomain(id);
        return Result.success();
    }

    /**
     * 查询当前站点页头/页脚两级导航树。
     *
     * @param position 可选位置筛选（{@code HEADER} / {@code FOOTER}）
     * @return 两级导航树
     */
    @SaCheckPermission("ext:portal:site:view")
    @GetMapping("/navs")
    public Result<List<PortalNavVO>> listNavs(
            @RequestParam(value = "position", required = false) String position
    ) {
        return Result.success(navAdminService.listNavTree(position));
    }

    /**
     * 新增门户导航节点。
     *
     * @param request 导航保存参数
     * @return 新增后的导航节点
     */
    @XssIgnore
    @SaCheckPermission("ext:portal:nav:manage")
    @OperateLog(module = "门户管理", type = OperateTypeEnum.INSERT, description = "新增门户导航节点")
    @PostMapping("/navs")
    public Result<PortalNavVO> createNav(@Valid @RequestBody PortalNavSaveRequest request) {
        return Result.success(navAdminService.createNav(request));
    }

    /**
     * 更新既有门户导航节点。
     *
     * @param id      导航节点主键
     * @param request 导航保存参数
     * @return 更新后的导航节点
     */
    @XssIgnore
    @SaCheckPermission("ext:portal:nav:manage")
    @OperateLog(module = "门户管理", type = OperateTypeEnum.UPDATE, description = "更新门户导航节点")
    @PutMapping("/navs/{id}")
    public Result<PortalNavVO> updateNav(
            @PathVariable Long id,
            @Valid @RequestBody PortalNavSaveRequest request
    ) {
        return Result.success(navAdminService.updateNav(id, request));
    }

    /**
     * 批量调整门户导航排序。
     *
     * @param request 排序参数
     * @return 空成功响应
     */
    @SaCheckPermission("ext:portal:nav:manage")
    @OperateLog(module = "门户管理", type = OperateTypeEnum.UPDATE, description = "批量排序门户导航")
    @PutMapping("/navs/reorder")
    public Result<Void> reorderNavs(@Valid @RequestBody PortalNavReorderRequest request) {
        navAdminService.reorderNavs(request);
        return Result.success();
    }

    /**
     * 物理删除导航节点（存在子节点时拒绝删除）。
     *
     * @param id 待删除导航主键
     * @return 空成功响应
     */
    @SaCheckPermission("ext:portal:nav:manage")
    @OperateLog(module = "门户管理", type = OperateTypeEnum.DELETE, description = "删除门户导航节点")
    @DeleteMapping("/navs/{id}")
    public Result<Void> deleteNav(@PathVariable Long id) {
        navAdminService.deleteNav(id);
        return Result.success();
    }
}
