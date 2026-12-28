package io.github.atengk.solid.security;

import lombok.RequiredArgsConstructor;
import org.springframework.web.servlet.config.annotation.InterceptorRegistry;
import org.springframework.web.servlet.config.annotation.WebMvcConfigurer;

/**
 * 跨启动壳共享 Spring MVC 拦截器配置：注册 {@link TenantAvailabilityInterceptor}（{@code order = 10}），位于 Sa-Token 鉴权之后生效。
 *
 * @author Ateng
 * @since 2026-11-25
 */
@RequiredArgsConstructor
public class SolidSecurityWebMvcConfigurer implements WebMvcConfigurer {

    private static final int TENANT_AVAILABILITY_INTERCEPTOR_ORDER = 10;

    private final TenantAvailabilityInterceptor tenantAvailabilityInterceptor;

    @Override
    public void addInterceptors(InterceptorRegistry registry) {
        registry.addInterceptor(tenantAvailabilityInterceptor)
                .addPathPatterns("/admin/**", "/app/**")
                .excludePathPatterns(
                        "/admin/auth/login-config",
                        "/admin/auth/captcha",
                        "/admin/auth/login",
                        "/admin/auth/logout",
                        "/admin/ext/auth-otp/send",
                        "/admin/ext/auth-social/authorize",
                        "/admin/ext/auth-social/callback",
                        "/admin/ext/auth-mfa/setup/**",
                        "/admin/ext/screen/ws",
                        "/app/auth/boot-config",
                        "/app/auth/tenants",
                        "/app/auth/wx-mp/login",
                        "/app/auth/wx-app/login",
                        "/app/auth/apple/login",
                        "/app/auth/sms/send",
                        "/app/auth/sms/login",
                        "/app/auth/mock/login",
                        "/app/auth/app-version/check",
                        "/app/auth/logout"
                )
                .order(TENANT_AVAILABILITY_INTERCEPTOR_ORDER);
    }
}
