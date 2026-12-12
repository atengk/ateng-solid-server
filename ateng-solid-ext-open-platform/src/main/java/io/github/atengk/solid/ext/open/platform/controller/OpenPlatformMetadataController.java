package io.github.atengk.solid.ext.open.platform.controller;

import cn.dev33.satoken.annotation.SaCheckLogin;
import cn.dev33.satoken.annotation.SaCheckPermission;
import io.github.atengk.boot.core.model.Result;
import io.github.atengk.solid.common.spi.open.OpenPlatformScopeDefinition;
import io.github.atengk.solid.common.spi.open.OpenWebhookEventDefinition;
import io.github.atengk.solid.ext.open.platform.support.OpenPlatformScopeRegistry;
import lombok.RequiredArgsConstructor;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

/**
 * 开放平台后台元数据目录控制器（路由前缀：{@code /admin/ext/open-platform}），动态聚合可授权 Scope 与可订阅事件目录。
 *
 * @author Ateng
 * @since 2026-12-12
 */
@RestController
@RequestMapping("/admin/ext/open-platform")
@SaCheckLogin
@RequiredArgsConstructor
@ConditionalOnProperty(prefix = "ateng.solid.ext.open-platform", name = "enabled", havingValue = "true")
public class OpenPlatformMetadataController {

    private final OpenPlatformScopeRegistry scopeRegistry;

    /**
     * 获取当前容器聚合注册的全部对外开放 API Scope 目录列表。
     *
     * @return Scope 定义列表
     */
    @SaCheckPermission("ext:open-platform:list")
    @GetMapping("/scopes")
    public Result<List<OpenPlatformScopeDefinition>> scopes() {
        return Result.success(scopeRegistry.listScopes());
    }

    /**
     * 获取当前容器聚合注册的全部出站 Webhook 标准事件目录列表（含示例载荷）。
     *
     * @return Webhook 事件定义列表
     */
    @SaCheckPermission("ext:open-platform:list")
    @GetMapping("/event-types")
    public Result<List<OpenWebhookEventDefinition>> eventTypes() {
        return Result.success(scopeRegistry.listEventDefinitions());
    }
}
