package io.github.atengk.solid.ext.open.platform.controller;

import cn.dev33.satoken.annotation.SaCheckLogin;
import cn.dev33.satoken.annotation.SaCheckPermission;
import io.github.atengk.boot.core.audit.OperateTypeEnum;
import io.github.atengk.boot.core.model.PageResult;
import io.github.atengk.boot.core.model.Result;
import io.github.atengk.boot.web.annotation.OperateLog;
import io.github.atengk.solid.ext.open.platform.request.OpenAppCreateRequest;
import io.github.atengk.solid.ext.open.platform.request.OpenAppPageQuery;
import io.github.atengk.solid.ext.open.platform.request.OpenAppStatusRequest;
import io.github.atengk.solid.ext.open.platform.request.OpenAppUpdateRequest;
import io.github.atengk.solid.ext.open.platform.request.SecretRotateRequest;
import io.github.atengk.solid.ext.open.platform.service.OpenAppManageService;
import io.github.atengk.solid.ext.open.platform.vo.OpenAppSecretCreatedVO;
import io.github.atengk.solid.ext.open.platform.vo.OpenAppVO;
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

/**
 * 开放平台入站应用凭据管理控制器（路由前缀：{@code /admin/ext/open-platform/apps}）。
 *
 * @author Ateng
 * @since 2026-12-12
 */
@RestController
@RequestMapping("/admin/ext/open-platform/apps")
@SaCheckLogin
@RequiredArgsConstructor
@ConditionalOnProperty(prefix = "ateng.solid.ext.open-platform", name = "enabled", havingValue = "true")
public class OpenAppController {

    private final OpenAppManageService openAppManageService;

    /**
     * 分页查询当前租户下的开放应用（永久脱敏密钥）。
     *
     * @param query 分页与筛选参数
     * @return 应用脱敏分页结果
     */
    @SaCheckPermission("ext:open-platform:list")
    @GetMapping("/page")
    public Result<PageResult<OpenAppVO>> page(@Valid OpenAppPageQuery query) {
        return Result.success(openAppManageService.pageApps(query));
    }

    /**
     * 查询单个开放应用脱敏详情（绝不提供明文密钥查询）。
     *
     * @param id 应用主键
     * @return 应用脱敏详情视图
     */
    @SaCheckPermission("ext:open-platform:list")
    @GetMapping("/{id}")
    public Result<OpenAppVO> detail(@PathVariable Long id) {
        return Result.success(openAppManageService.getAppDetail(id));
    }

    /**
     * 新增开放应用并签发高熵凭据（仅本次响应一次性返回明文 {@code appSecret}）。
     *
     * @param request 新增应用参数
     * @return 包含一次性明文密钥的响应视图
     */
    @SaCheckPermission("ext:open-platform:create")
    @OperateLog(module = "开放平台", type = OperateTypeEnum.INSERT, description = "新增开放应用")
    @PostMapping
    public Result<OpenAppSecretCreatedVO> create(@Valid @RequestBody OpenAppCreateRequest request) {
        return Result.success(openAppManageService.createApp(request));
    }

    /**
     * 编辑开放应用基础配置（不允许修改 {@code appKey}）。
     *
     * @param id      应用主键
     * @param request 编辑参数
     * @return 空成功响应
     */
    @SaCheckPermission("ext:open-platform:update")
    @OperateLog(module = "开放平台", type = OperateTypeEnum.UPDATE, description = "编辑开放应用")
    @PutMapping("/{id}")
    public Result<Void> update(
            @PathVariable Long id,
            @Valid @RequestBody OpenAppUpdateRequest request
    ) {
        openAppManageService.updateApp(id, request);
        return Result.success();
    }

    /**
     * 切换开放应用启停状态（0 正常 / 1 停用）。
     *
     * @param id      应用主键
     * @param request 目标状态请求
     * @return 空成功响应
     */
    @SaCheckPermission("ext:open-platform:update")
    @OperateLog(module = "开放平台", type = OperateTypeEnum.UPDATE, description = "切换开放应用状态")
    @PutMapping("/{id}/status")
    public Result<Void> updateStatus(
            @PathVariable Long id,
            @Valid @RequestBody OpenAppStatusRequest request
    ) {
        openAppManageService.updateStatus(id, request);
        return Result.success();
    }

    /**
     * 逻辑删除开放应用，并自动解除同一租户下关联 Webhook 端点的 {@code app_id} 绑定。
     *
     * @param id 应用主键
     * @return 空成功响应
     */
    @SaCheckPermission("ext:open-platform:delete")
    @OperateLog(module = "开放平台", type = OperateTypeEnum.DELETE, description = "删除开放应用")
    @DeleteMapping("/{id}")
    public Result<Void> delete(@PathVariable Long id) {
        openAppManageService.deleteApp(id);
        return Result.success();
    }

    /**
     * 执行双密钥平滑轮换并一次性返回新明文主密钥 {@code appSecret}。
     *
     * @param id      应用主键
     * @param request 可选轮换宽限参数
     * @return 新主密钥一次性明文视图
     */
    @SaCheckPermission("ext:open-platform:rotate-secret")
    @OperateLog(module = "开放平台", type = OperateTypeEnum.UPDATE, description = "轮换开放应用密钥")
    @PostMapping("/{id}/rotate-secret")
    public Result<OpenAppSecretCreatedVO> rotateSecret(
            @PathVariable Long id,
            @RequestBody(required = false) SecretRotateRequest request
    ) {
        return Result.success(openAppManageService.rotateSecret(id, request));
    }

    /**
     * 立即吊销当前应用处于宽限期内的副密钥并广播集群缓存驱逐。
     *
     * @param id 应用主键
     * @return 空成功响应
     */
    @SaCheckPermission("ext:open-platform:rotate-secret")
    @OperateLog(module = "开放平台", type = OperateTypeEnum.UPDATE, description = "吊销开放应用副密钥")
    @PostMapping("/{id}/revoke-secondary-secret")
    public Result<Void> revokeSecondarySecret(@PathVariable Long id) {
        openAppManageService.revokeSecondarySecret(id);
        return Result.success();
    }
}
