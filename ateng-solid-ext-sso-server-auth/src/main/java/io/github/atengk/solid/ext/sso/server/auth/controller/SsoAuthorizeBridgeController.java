package io.github.atengk.solid.ext.sso.server.auth.controller;

import cn.dev33.satoken.annotation.SaCheckLogin;
import io.github.atengk.boot.core.model.Result;
import io.github.atengk.solid.ext.sso.server.auth.request.SsoAuthorizeConfirmRequest;
import io.github.atengk.solid.ext.sso.server.auth.request.SsoAuthorizeInspectRequest;
import io.github.atengk.solid.ext.sso.server.auth.service.SsoAuthorizeBridgeService;
import io.github.atengk.solid.ext.sso.server.auth.vo.SsoAuthorizeConfirmVO;
import io.github.atengk.solid.ext.sso.server.auth.vo.SsoAuthorizeInspectVO;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * SPA 两阶段授权同意桥接控制器（路由前缀：{@code /admin/ext/sso-server/authorize}）。
 * <p>
 * 仅要求登录态且不挂载管理台 {@code 6100x} 权限码，确保零菜单纯 SSO 员工可正常完成授权确认与回跳。
 * </p>
 *
 * @author Ateng
 * @since 2026-12-15
 */
@Validated
@RestController
@RequestMapping("/admin/ext/sso-server/authorize")
@RequiredArgsConstructor
@SaCheckLogin
@ConditionalOnProperty(prefix = "ateng.solid.ext.sso-server", name = "enabled", havingValue = "true")
public class SsoAuthorizeBridgeController {

    private final SsoAuthorizeBridgeService authorizeBridgeService;

    /**
     * 探测并推进待决授权请求（{@code req1 -> req2} 或免同意直跳 / 触发重登）。
     *
     * @param request 探测请求参数
     * @return 授权推进决策与同意页展示信息
     */
    @PostMapping("/inspect")
    public Result<SsoAuthorizeInspectVO> inspect(@Valid @RequestBody SsoAuthorizeInspectRequest request) {
        return Result.success(authorizeBridgeService.inspect(request));
    }

    /**
     * 确认批准或拒绝绑定态 {@code req2} 授权请求并返回回调跳转地址。
     *
     * @param request 确认请求参数
     * @return 客户端回调重定向视图
     */
    @PostMapping("/confirm")
    public Result<SsoAuthorizeConfirmVO> confirm(@Valid @RequestBody SsoAuthorizeConfirmRequest request) {
        return Result.success(authorizeBridgeService.confirm(request));
    }
}
