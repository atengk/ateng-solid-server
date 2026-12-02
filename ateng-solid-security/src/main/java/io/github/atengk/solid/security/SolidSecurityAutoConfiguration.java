package io.github.atengk.solid.security;

import io.github.atengk.boot.satoken.autoconfigure.AtengSaTokenAutoConfiguration;
import io.github.atengk.boot.satoken.cache.UserRolePermissionLoader;
import io.github.atengk.boot.satoken.spi.TenantHeaderSwitchValidator;
import io.github.atengk.boot.web.audit.OperateLogStorageProvider;
import io.github.atengk.boot.web.autoconfigure.AtengWebAutoConfiguration;
import io.github.atengk.solid.common.properties.SolidTenantProperties;
import io.github.atengk.solid.system.api.service.RemoteAuditLogService;
import io.github.atengk.solid.system.api.service.RemotePermissionService;
import io.github.atengk.solid.system.api.service.RemoteTenantService;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnWebApplication;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;

/**
 * 共享 MVC 运行时安全护栏自动装配：按需条件注册权限加载、超管切租户复核、租户运行时可用性拦截及操作审计委派 SPI，
 * 并显式前置排序以在底座默认回退 Bean 之前生效。
 *
 * @author Ateng
 * @since 2026-11-29
 */
@AutoConfiguration(before = {
        AtengWebAutoConfiguration.class,
        AtengSaTokenAutoConfiguration.class
})
@EnableConfigurationProperties(SolidTenantProperties.class)
public class SolidSecurityAutoConfiguration {

    /**
     * 注册 Sa-Token 二级权限缓存回源加载器（仅当容器中存在 {@link RemotePermissionService} 时装配）。
     *
     * @param remotePermissionService 远程权限服务契约
     * @return 权限加载器实例
     */
    @Bean
    @ConditionalOnBean(RemotePermissionService.class)
    @ConditionalOnMissingBean(UserRolePermissionLoader.class)
    public SolidUserRolePermissionLoader solidUserRolePermissionLoader(
            RemotePermissionService remotePermissionService
    ) {
        return new SolidUserRolePermissionLoader(remotePermissionService);
    }

    /**
     * 注册平台超管跨租户切换请求头权威校验器（仅当容器中存在 {@link RemoteTenantService} 时装配）。
     *
     * @param remoteTenantService 远程租户服务契约
     * @param tenantProperties    多租户配置属性
     * @return 切租户校验器实例
     */
    @Bean
    @ConditionalOnBean(RemoteTenantService.class)
    @ConditionalOnMissingBean(TenantHeaderSwitchValidator.class)
    public TenantHeaderSwitchValidatorImpl tenantHeaderSwitchValidator(
            RemoteTenantService remoteTenantService,
            SolidTenantProperties tenantProperties
    ) {
        return new TenantHeaderSwitchValidatorImpl(remoteTenantService, tenantProperties);
    }

    /**
     * 注册运行时租户可用性前置拦截器（仅在 Servlet Web 环境且存在 {@link RemoteTenantService} 时装配）。
     *
     * @param remoteTenantService   远程租户服务契约
     * @param solidTenantProperties 多租户配置属性
     * @return 租户可用性拦截器实例
     */
    @Bean
    @ConditionalOnWebApplication(type = ConditionalOnWebApplication.Type.SERVLET)
    @ConditionalOnBean(RemoteTenantService.class)
    @ConditionalOnMissingBean(TenantAvailabilityInterceptor.class)
    public TenantAvailabilityInterceptor tenantAvailabilityInterceptor(
            RemoteTenantService remoteTenantService,
            SolidTenantProperties solidTenantProperties
    ) {
        return new TenantAvailabilityInterceptor(remoteTenantService, solidTenantProperties);
    }

    /**
     * 注册共享安全 MVC 拦截器配置（仅在 Servlet Web 环境且存在 {@link TenantAvailabilityInterceptor} 时装配）。
     *
     * @param tenantAvailabilityInterceptor 租户可用性拦截器
     * @return MVC 配置器实例
     */
    @Bean
    @ConditionalOnWebApplication(type = ConditionalOnWebApplication.Type.SERVLET)
    @ConditionalOnBean(TenantAvailabilityInterceptor.class)
    @ConditionalOnMissingBean(SolidSecurityWebMvcConfigurer.class)
    public SolidSecurityWebMvcConfigurer solidSecurityWebMvcConfigurer(
            TenantAvailabilityInterceptor tenantAvailabilityInterceptor
    ) {
        return new SolidSecurityWebMvcConfigurer(tenantAvailabilityInterceptor);
    }

    /**
     * 注册操作审计委派存储提供器（仅当容器中存在 {@link RemoteAuditLogService} 时装配）。
     *
     * @param remoteAuditLogService 远程审计服务契约
     * @return 操作审计存储提供器实例
     */
    @Bean
    @ConditionalOnBean(RemoteAuditLogService.class)
    @ConditionalOnMissingBean(OperateLogStorageProvider.class)
    public SolidOperateLogStorageProvider solidOperateLogStorageProvider(
            RemoteAuditLogService remoteAuditLogService
    ) {
        return new SolidOperateLogStorageProvider(remoteAuditLogService);
    }
}
