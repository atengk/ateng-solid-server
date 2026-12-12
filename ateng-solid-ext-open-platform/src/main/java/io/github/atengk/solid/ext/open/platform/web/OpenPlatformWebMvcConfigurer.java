package io.github.atengk.solid.ext.open.platform.web;

import org.springframework.web.servlet.config.annotation.InterceptorRegistry;
import org.springframework.web.servlet.config.annotation.WebMvcConfigurer;

/**
 * 开放平台 MVC 拦截器注册器，将 {@link OpenPlatformScopeInterceptor} 严格绑定至 {@code /open/**} 路径且后置于前置安全拦截器。
 *
 * @author Ateng
 * @since 2026-12-12
 */
public class OpenPlatformWebMvcConfigurer implements WebMvcConfigurer {

    private static final int OPEN_SCOPE_INTERCEPTOR_ORDER = 200;

    private final OpenPlatformScopeInterceptor openPlatformScopeInterceptor;

    public OpenPlatformWebMvcConfigurer(OpenPlatformScopeInterceptor openPlatformScopeInterceptor) {
        this.openPlatformScopeInterceptor = openPlatformScopeInterceptor;
    }

    @Override
    public void addInterceptors(InterceptorRegistry registry) {
        registry.addInterceptor(openPlatformScopeInterceptor)
                .addPathPatterns("/open/**")
                .order(OPEN_SCOPE_INTERCEPTOR_ORDER);
    }
}
