package io.github.atengk.solid.ext.sso.server.auth.autoconfigure;

import io.github.atengk.boot.web.trace.TraceFilter;
import io.github.atengk.solid.ext.sso.server.api.properties.SolidExtSsoServerProperties;
import io.github.atengk.solid.ext.sso.server.auth.cache.SsoAuthRuntimeCache;
import io.github.atengk.solid.ext.sso.server.auth.web.SsoServerMonolithCorsFilter;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingClass;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.boot.autoconfigure.condition.ConditionalOnWebApplication;
import org.springframework.boot.web.servlet.FilterRegistrationBean;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/**
 * 单体模式（无 Dubbo / 非 Cloud 网关环境）独立路径级动态 CORS 过滤器配置。
 * <p>
 * 仅精确绑定 5 个标准 OAuth2/OIDC 跨源端点，绝不写入全局 {@code CorsOriginProvider}，避免污染 {@code /admin/**}。
 * </p>
 *
 * @author Ateng
 * @since 2026-12-15
 */
@Configuration(proxyBeanMethods = false)
@ConditionalOnProperty(prefix = "ateng.solid.ext.sso-server", name = "enabled", havingValue = "true")
@ConditionalOnWebApplication(type = ConditionalOnWebApplication.Type.SERVLET)
@ConditionalOnMissingClass("org.apache.dubbo.config.annotation.DubboReference")
public class SsoServerMonolithCorsConfiguration {

    /**
     * 注册优先级高于全局 {@code CorsFilter} 的路径级动态 CORS 过滤器。
     *
     * @param runtimeCache 运行时短缓存（含启用客户端 {@code allowed_origins} 并集）
     * @param properties   统一身份源配置属性（含受控自定义 Scheme 白名单）
     * @return 过滤器注册 Bean
     */
    @Bean
    public FilterRegistrationBean<SsoServerMonolithCorsFilter> ssoServerMonolithCorsFilterRegistration(
            SsoAuthRuntimeCache runtimeCache,
            SolidExtSsoServerProperties properties
    ) {
        FilterRegistrationBean<SsoServerMonolithCorsFilter> registration =
                new FilterRegistrationBean<>(new SsoServerMonolithCorsFilter(runtimeCache, properties));
        registration.addUrlPatterns(
                SsoServerMonolithCorsFilter.WELL_KNOWN_DISCOVERY,
                SsoServerMonolithCorsFilter.WELL_KNOWN_JWKS,
                SsoServerMonolithCorsFilter.OAUTH2_TOKEN,
                SsoServerMonolithCorsFilter.OAUTH2_USERINFO,
                SsoServerMonolithCorsFilter.OAUTH2_REVOKE
        );
        registration.setOrder(TraceFilter.ORDER + 10);
        return registration;
    }
}
