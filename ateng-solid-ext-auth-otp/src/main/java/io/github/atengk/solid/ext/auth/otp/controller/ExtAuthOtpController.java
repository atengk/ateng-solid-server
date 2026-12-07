package io.github.atengk.solid.ext.auth.otp.controller;

import io.github.atengk.boot.core.model.Result;
import io.github.atengk.boot.satoken.annotation.Anonymous;
import io.github.atengk.boot.web.ratelimit.annotation.LimitType;
import io.github.atengk.boot.web.ratelimit.annotation.RateLimiter;
import io.github.atengk.boot.web.util.IpUtil;
import io.github.atengk.solid.common.constant.SolidConstants;
import io.github.atengk.solid.ext.auth.otp.request.SendOtpRequest;
import io.github.atengk.solid.ext.auth.otp.service.ExtAuthOtpService;
import io.github.atengk.solid.ext.auth.otp.vo.SendOtpVO;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * 双通道验证码登录匿名发码控制器（路由前缀：{@code /admin/ext/auth-otp}），
 * 仅在 {@code ateng.solid.ext.auth-otp.enabled=true} 时挂载生效。
 *
 * @author Ateng
 * @since 2026-12-07
 */
@RestController
@RequestMapping("/admin/ext/auth-otp")
@RequiredArgsConstructor
@ConditionalOnProperty(prefix = "ateng.solid.ext.auth-otp", name = "enabled", havingValue = "true")
public class ExtAuthOtpController {

    private final ExtAuthOtpService extAuthOtpService;

    /**
     * 发送短信或邮箱一次性登录验证码（匿名开放，叠加客户端 IP 防洪限流）。
     *
     * @param request        发码请求载荷
     * @param tenantIdHeader 可选工作租户请求头（与 {@code /admin/auth/login} 保持对称兜底）
     * @param httpRequest    当前 HTTP 请求（解析客户端来源 IP）
     * @return 同口径脱敏发码响应视图
     */
    @Anonymous
    @RateLimiter(limitType = LimitType.IP, key = "'ext:auth-otp:send'", count = 60, time = 60)
    @PostMapping("/send")
    public Result<SendOtpVO> send(
            @Valid @RequestBody SendOtpRequest request,
            @RequestHeader(value = SolidConstants.TENANT_HEADER_NAME, required = false) String tenantIdHeader,
            HttpServletRequest httpRequest
    ) {
        String clientIp = IpUtil.getClientIp(httpRequest);
        return Result.success(extAuthOtpService.sendOtp(request, tenantIdHeader, clientIp));
    }
}
