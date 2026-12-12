package io.github.atengk.solid.ext.open.platform.controller;

import cn.dev33.satoken.annotation.SaCheckLogin;
import cn.dev33.satoken.annotation.SaCheckPermission;
import io.github.atengk.boot.core.audit.OperateTypeEnum;
import io.github.atengk.boot.core.model.PageResult;
import io.github.atengk.boot.core.model.Result;
import io.github.atengk.boot.web.annotation.OperateLog;
import io.github.atengk.solid.ext.open.platform.request.OpenWebhookCreateRequest;
import io.github.atengk.solid.ext.open.platform.request.OpenWebhookPageQuery;
import io.github.atengk.solid.ext.open.platform.request.OpenWebhookStatusRequest;
import io.github.atengk.solid.ext.open.platform.request.OpenWebhookUpdateRequest;
import io.github.atengk.solid.ext.open.platform.request.SecretRotateRequest;
import io.github.atengk.solid.ext.open.platform.service.OpenWebhookManageService;
import io.github.atengk.solid.ext.open.platform.vo.OpenWebhookSecretCreatedVO;
import io.github.atengk.solid.ext.open.platform.vo.OpenWebhookTestResultVO;
import io.github.atengk.solid.ext.open.platform.vo.OpenWebhookVO;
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
 * 开放平台出站 Webhook 订阅治理控制器（路由前缀：{@code /admin/ext/open-platform/webhooks}）。
 *
 * @author Ateng
 * @since 2026-12-12
 */
@RestController
@RequestMapping("/admin/ext/open-platform/webhooks")
@SaCheckLogin
@RequiredArgsConstructor
@ConditionalOnProperty(prefix = "ateng.solid.ext.open-platform", name = "enabled", havingValue = "true")
public class OpenWebhookController {

    private final OpenWebhookManageService openWebhookManageService;

    /**
     * 分页查询当前租户下的出站 Webhook 订阅端点（密钥永久脱敏）。
     *
     * @param query 分页与筛选参数
     * @return 脱敏订阅分页结果
     */
    @SaCheckPermission("ext:open-platform:list")
    @GetMapping("/page")
    public Result<PageResult<OpenWebhookVO>> page(@Valid OpenWebhookPageQuery query) {
        return Result.success(openWebhookManageService.pageWebhooks(query));
    }

    /**
     * 查询单个出站 Webhook 订阅详情。
     *
     * @param id 订阅端点主键
     * @return 脱敏订阅详情视图
     */
    @SaCheckPermission("ext:open-platform:list")
    @GetMapping("/{id}")
    public Result<OpenWebhookVO> detail(@PathVariable Long id) {
        return Result.success(openWebhookManageService.getWebhookDetail(id));
    }

    /**
     * 新增出站 Webhook 订阅端点（执行 SSRF 预检并一次性返回明文 {@code whsec_} 密钥）。
     *
     * @param request 新增订阅请求参数
     * @return 包含一次性明文密钥的响应视图
     */
    @SaCheckPermission("ext:open-platform:webhook")
    @OperateLog(module = "开放平台", type = OperateTypeEnum.INSERT, description = "新增 Webhook 订阅")
    @PostMapping
    public Result<OpenWebhookSecretCreatedVO> create(@Valid @RequestBody OpenWebhookCreateRequest request) {
        return Result.success(openWebhookManageService.createWebhook(request));
    }

    /**
     * 编辑出站 Webhook 订阅端点。
     *
     * @param id      订阅端点主键
     * @param request 编辑参数
     * @return 空成功响应
     */
    @SaCheckPermission("ext:open-platform:webhook")
    @OperateLog(module = "开放平台", type = OperateTypeEnum.UPDATE, description = "编辑 Webhook 订阅")
    @PutMapping("/{id}")
    public Result<Void> update(
            @PathVariable Long id,
            @Valid @RequestBody OpenWebhookUpdateRequest request
    ) {
        openWebhookManageService.updateWebhook(id, request);
        return Result.success();
    }

    /**
     * 切换出站 Webhook 订阅启停状态（{@code ACTIVE} / {@code DISABLED}）。
     *
     * @param id      订阅端点主键
     * @param request 状态请求
     * @return 空成功响应
     */
    @SaCheckPermission("ext:open-platform:webhook")
    @OperateLog(module = "开放平台", type = OperateTypeEnum.UPDATE, description = "切换 Webhook 订阅状态")
    @PutMapping("/{id}/status")
    public Result<Void> updateStatus(
            @PathVariable Long id,
            @Valid @RequestBody OpenWebhookStatusRequest request
    ) {
        openWebhookManageService.updateStatus(id, request);
        return Result.success();
    }

    /**
     * 逻辑删除出站 Webhook 订阅端点并广播集群缓存驱逐。
     *
     * @param id 订阅端点主键
     * @return 空成功响应
     */
    @SaCheckPermission("ext:open-platform:webhook")
    @OperateLog(module = "开放平台", type = OperateTypeEnum.DELETE, description = "删除 Webhook 订阅")
    @DeleteMapping("/{id}")
    public Result<Void> delete(@PathVariable Long id) {
        openWebhookManageService.deleteWebhook(id);
        return Result.success();
    }

    /**
     * 执行 Webhook 双密钥平滑轮换并一次性返回新明文 {@code whsec_}。
     *
     * @param id      订阅端点主键
     * @param request 可选轮换宽限参数
     * @return 新一次性明文密钥响应视图
     */
    @SaCheckPermission("ext:open-platform:rotate-secret")
    @OperateLog(module = "开放平台", type = OperateTypeEnum.UPDATE, description = "轮换 Webhook 密钥")
    @PostMapping("/{id}/rotate-secret")
    public Result<OpenWebhookSecretCreatedVO> rotateSecret(
            @PathVariable Long id,
            @RequestBody(required = false) SecretRotateRequest request
    ) {
        return Result.success(openWebhookManageService.rotateSecret(id, request));
    }

    /**
     * 立即吊销正在宽限期内的 Webhook 副密钥并驱逐集群缓存。
     *
     * @param id 订阅端点主键
     * @return 空成功响应
     */
    @SaCheckPermission("ext:open-platform:rotate-secret")
    @OperateLog(module = "开放平台", type = OperateTypeEnum.UPDATE, description = "吊销 Webhook 副密钥")
    @PostMapping("/{id}/revoke-secondary-secret")
    public Result<Void> revokeSecondarySecret(@PathVariable Long id) {
        openWebhookManageService.revokeSecondarySecret(id);
        return Result.success();
    }

    /**
     * 立即触发管理台测试推送（{@code is_test = 1}，不计入熔断失败计数、不进入重试队列）。
     *
     * @param id 订阅端点主键
     * @return 测试投递即时诊断结果视图
     */
    @SaCheckPermission("ext:open-platform:webhook")
    @OperateLog(module = "开放平台", type = OperateTypeEnum.OTHER, description = "测试推送 Webhook")
    @PostMapping("/{id}/test")
    public Result<OpenWebhookTestResultVO> testDelivery(@PathVariable Long id) {
        return Result.success(openWebhookManageService.testWebhook(id));
    }

    /**
     * 手动复位处于 {@code CIRCUIT_OPEN} 熔断状态的订阅端点并清零静默跳过计数。
     *
     * @param id 订阅端点主键
     * @return 空成功响应
     */
    @SaCheckPermission("ext:open-platform:webhook")
    @OperateLog(module = "开放平台", type = OperateTypeEnum.UPDATE, description = "手动重置 Webhook 熔断")
    @PostMapping("/{id}/reset-circuit")
    public Result<Void> resetCircuit(@PathVariable Long id) {
        openWebhookManageService.resetCircuit(id);
        return Result.success();
    }
}
