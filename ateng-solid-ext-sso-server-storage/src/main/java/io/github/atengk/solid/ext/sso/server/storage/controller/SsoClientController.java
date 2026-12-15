package io.github.atengk.solid.ext.sso.server.storage.controller;

import cn.dev33.satoken.annotation.SaCheckLogin;
import cn.dev33.satoken.annotation.SaCheckPermission;
import io.github.atengk.boot.core.audit.OperateTypeEnum;
import io.github.atengk.boot.core.model.PageResult;
import io.github.atengk.boot.core.model.Result;
import io.github.atengk.boot.web.annotation.OperateLog;
import io.github.atengk.solid.ext.sso.server.storage.request.SsoClientCreateRequest;
import io.github.atengk.solid.ext.sso.server.storage.request.SsoClientPageQuery;
import io.github.atengk.solid.ext.sso.server.storage.request.SsoClientRotateSecretRequest;
import io.github.atengk.solid.ext.sso.server.storage.request.SsoClientStatusRequest;
import io.github.atengk.solid.ext.sso.server.storage.request.SsoClientUpdateRequest;
import io.github.atengk.solid.ext.sso.server.storage.service.SsoClientService;
import io.github.atengk.solid.ext.sso.server.storage.vo.SsoClientSecretOnceVO;
import io.github.atengk.solid.ext.sso.server.storage.vo.SsoClientVO;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * 管理台统一身份源客户端应用治理控制器（路由前缀：{@code /admin/ext/sso-server/clients}）。
 *
 * @author Ateng
 * @since 2026-12-15
 */
@Validated
@RestController
@RequestMapping("/admin/ext/sso-server/clients")
@RequiredArgsConstructor
@SaCheckLogin
@ConditionalOnProperty(prefix = "ateng.solid.ext.sso-server", name = "enabled", havingValue = "true")
public class SsoClientController {

    private final SsoClientService ssoClientService;

    /**
     * 分页查询当前生效租户下的客户端应用列表。
     *
     * @param query 分页与筛选参数
     * @return 标准分页结果
     */
    @SaCheckPermission("ext:sso-server:list")
    @GetMapping("/page")
    public Result<PageResult<SsoClientVO>> page(SsoClientPageQuery query) {
        return Result.success(ssoClientService.pageClients(query));
    }

    /**
     * 查询当前生效租户下指定客户端应用详情。
     *
     * @param id 客户端主键
     * @return 客户端脱敏视图
     */
    @SaCheckPermission("ext:sso-server:list")
    @GetMapping("/{id}")
    public Result<SsoClientVO> detail(@PathVariable("id") Long id) {
        return Result.success(ssoClientService.getClientDetail(id));
    }

    /**
     * 新增统一身份源客户端应用（机密客户端仅本次响应返回一次性明文密钥）。
     *
     * @param request 创建请求参数
     * @return 创建结果与可选一次性密钥
     */
    @OperateLog(module = "统一身份源", type = OperateTypeEnum.INSERT, description = "新增 OIDC 客户端应用")
    @SaCheckPermission("ext:sso-server:create")
    @PostMapping
    public Result<SsoClientSecretOnceVO> create(@Valid @RequestBody SsoClientCreateRequest request) {
        return Result.success(ssoClientService.createClient(request));
    }

    /**
     * 编辑当前生效租户下的客户端应用配置（锁定 {@code clientId} 与 {@code clientType}）。
     *
     * @param id      客户端主键
     * @param request 编辑请求参数
     * @return 更新后的客户端脱敏视图
     */
    @OperateLog(module = "统一身份源", type = OperateTypeEnum.UPDATE, description = "编辑 OIDC 客户端应用配置")
    @SaCheckPermission("ext:sso-server:update")
    @PutMapping("/{id}")
    public Result<SsoClientVO> update(
            @PathVariable("id") Long id,
            @Valid @RequestBody SsoClientUpdateRequest request
    ) {
        return Result.success(ssoClientService.updateClient(id, request));
    }

    /**
     * 切换客户端启停状态（停用时刷新 CORS 投影并广播吊销活跃令牌）。
     *
     * @param id      客户端主键
     * @param request 目标状态请求
     * @return 空成功响应
     */
    @OperateLog(module = "统一身份源", type = OperateTypeEnum.UPDATE, description = "切换 OIDC 客户端启停状态")
    @SaCheckPermission("ext:sso-server:update")
    @PutMapping("/{id}/status")
    public Result<Void> updateStatus(
            @PathVariable("id") Long id,
            @Valid @RequestBody SsoClientStatusRequest request
    ) {
        ssoClientService.updateClientStatus(id, request.getStatus());
        return Result.success();
    }

    /**
     * 逻辑删除客户端应用并广播驱逐与令牌吊销事件。
     *
     * @param id 客户端主键
     * @return 空成功响应
     */
    @OperateLog(module = "统一身份源", type = OperateTypeEnum.DELETE, description = "删除 OIDC 客户端应用")
    @SaCheckPermission("ext:sso-server:delete")
    @DeleteMapping("/{id}")
    public Result<Void> delete(@PathVariable("id") Long id) {
        ssoClientService.deleteClient(id);
        return Result.success();
    }

    /**
     * 轮换机密客户端密钥并按宽限期保留旧主密钥至副密钥槽位。
     *
     * @param id      客户端主键
     * @param request 可选宽限期设置
     * @return 更新结果与一次性新明文密钥
     */
    @OperateLog(module = "统一身份源", type = OperateTypeEnum.UPDATE, description = "轮换 OIDC 机密客户端密钥")
    @SaCheckPermission("ext:sso-server:rotate-secret")
    @PostMapping("/{id}/rotate-secret")
    public Result<SsoClientSecretOnceVO> rotateSecret(
            @PathVariable("id") Long id,
            @RequestBody(required = false) SsoClientRotateSecretRequest request
    ) {
        Integer graceHours = request != null ? request.getGraceHours() : null;
        return Result.success(ssoClientService.rotateClientSecret(id, graceHours));
    }

    /**
     * 立即作废机密客户端处于宽限期的副密钥。
     *
     * @param id 客户端主键
     * @return 更新后的客户端脱敏视图
     */
    @OperateLog(module = "统一身份源", type = OperateTypeEnum.UPDATE, description = "立即作废 OIDC 客户端副密钥")
    @SaCheckPermission("ext:sso-server:rotate-secret")
    @PostMapping("/{id}/revoke-secondary-secret")
    public Result<SsoClientVO> revokeSecondarySecret(@PathVariable("id") Long id) {
        return Result.success(ssoClientService.revokeSecondarySecret(id));
    }
}
