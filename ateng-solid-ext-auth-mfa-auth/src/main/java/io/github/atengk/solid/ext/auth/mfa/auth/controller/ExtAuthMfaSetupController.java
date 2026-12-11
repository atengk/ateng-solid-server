package io.github.atengk.solid.ext.auth.mfa.auth.controller;

import io.github.atengk.boot.core.model.Result;
import io.github.atengk.boot.satoken.annotation.Anonymous;
import io.github.atengk.boot.web.ratelimit.annotation.LimitType;
import io.github.atengk.boot.web.ratelimit.annotation.RateLimiter;
import io.github.atengk.boot.web.util.IpUtil;
import io.github.atengk.solid.ext.auth.mfa.auth.request.MfaSetupInitRequest;
import io.github.atengk.solid.ext.auth.mfa.auth.service.ExtAuthMfaSetupService;
import io.github.atengk.solid.ext.auth.mfa.auth.vo.MfaSetupInitVO;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * 强制首绑 MFA 挑战初始化控制器（路由前缀：{@code /admin/ext/auth-mfa/setup}）。
 * <p>
 * 全扩展中唯一面向未登录态放行（{@link Anonymous}）的端点，严格受 IP 限流与一次性 {@code SETUP} 挑战令牌约束；
 * 仅在 {@code ateng.solid.ext.auth-mfa.enabled=true} 时挂载生效。
 * </p>
 *
 * @author Ateng
 * @since 2026-12-11
 */
@Validated
@RestController
@RequestMapping("/admin/ext/auth-mfa/setup")
@RequiredArgsConstructor
@ConditionalOnProperty(prefix = "ateng.solid.ext.auth-mfa", name = "enabled", havingValue = "true")
public class ExtAuthMfaSetupController {

    private final ExtAuthMfaSetupService extAuthMfaSetupService;

    /**
     * 基于有效 {@code SETUP} 挑战令牌幂等获取或初始化扫码开户密钥与二维码 URI。
     *
     * @param request     强制首绑初始化请求参数
     * @param httpRequest 当前 HTTP 请求（解析客户端来源 IP 供 {@code 101004} 防爆破核查）
     * @return 开户密钥、{@code otpauth://totp/} URI 与剩余有效秒数
     */
    @Anonymous
    @RateLimiter(limitType = LimitType.IP, key = "'ext:auth-mfa:setup:init'", count = 30, time = 60)
    @PostMapping("/init")
    public Result<MfaSetupInitVO> initSetup(
            @Valid @RequestBody MfaSetupInitRequest request,
            HttpServletRequest httpRequest
    ) {
        String clientIp = IpUtil.getClientIp(httpRequest);
        return Result.success(extAuthMfaSetupService.initSetup(request, clientIp));
    }
}
