package io.github.atengk.solid.ext.auth.social.auth.controller;

import io.github.atengk.boot.core.model.Result;
import io.github.atengk.boot.satoken.annotation.Anonymous;
import io.github.atengk.boot.web.ratelimit.annotation.LimitType;
import io.github.atengk.boot.web.ratelimit.annotation.RateLimiter;
import io.github.atengk.solid.common.constant.SolidConstants;
import io.github.atengk.solid.ext.auth.social.auth.request.SocialAuthorizeRequest;
import io.github.atengk.solid.ext.auth.social.auth.request.SocialCallbackRequest;
import io.github.atengk.solid.ext.auth.social.auth.service.ExtAuthSocialService;
import io.github.atengk.solid.ext.auth.social.auth.vo.SocialAuthorizeVO;
import io.github.atengk.solid.ext.auth.social.auth.vo.SocialCallbackVO;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * 第三方社交登录与绑定协议控制器（路由前缀：{@code /admin/ext/auth-social}），
 * 仅暴露匿名防洪保护的 {@code /authorize} 与 {@code /callback} 入口；个人绑定管理端由存储切片独立承载。
 *
 * @author Ateng
 * @since 2026-12-08
 */
@RestController
@RequestMapping("/admin/ext/auth-social")
@RequiredArgsConstructor
@ConditionalOnProperty(prefix = "ateng.solid.ext.auth-social", name = "enabled", havingValue = "true")
public class ExtAuthSocialController {

    private final ExtAuthSocialService extAuthSocialService;

    /**
     * 申请指定社交渠道的第三方授权跳转链接（支持未登录 {@code login} 与个人中心 {@code bind} 双模式）。
     *
     * @param request        授权请求体
     * @param tenantIdHeader 可选工作租户请求头兜底（仅 {@code mode=login} 生效）
     * @return 授权跳转链接视图
     */
    @Anonymous
    @RateLimiter(limitType = LimitType.IP, key = "'ext:auth-social:authorize'", count = 60, time = 60)
    @PostMapping("/authorize")
    public Result<SocialAuthorizeVO> authorize(
            @Valid @RequestBody SocialAuthorizeRequest request,
            @RequestHeader(value = SolidConstants.TENANT_HEADER_NAME, required = false) String tenantIdHeader
    ) {
        return Result.success(extAuthSocialService.authorize(request, tenantIdHeader));
    }

    /**
     * 处理第三方授权回调，完成防伪 {@code state} 消费、服务端换码归一并输出四态分流结果。
     *
     * @param request 回调参数载荷
     * @return 四态回调响应视图
     */
    @Anonymous
    @RateLimiter(limitType = LimitType.IP, key = "'ext:auth-social:callback'", count = 60, time = 60)
    @PostMapping("/callback")
    public Result<SocialCallbackVO> callback(@Valid @RequestBody SocialCallbackRequest request) {
        return Result.success(extAuthSocialService.callback(request));
    }
}
