package io.github.atengk.solid.cloud.auth.config;

import io.github.atengk.solid.system.api.service.RemoteAuditLogService;
import io.github.atengk.solid.system.api.service.RemoteExtensionService;
import io.github.atengk.solid.system.api.service.RemotePermissionService;
import io.github.atengk.solid.system.api.service.RemoteTenantService;
import io.github.atengk.solid.system.api.service.RemoteUserService;
import org.apache.dubbo.config.annotation.DubboReference;
import org.apache.dubbo.config.spring.ReferenceBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/**
 * 微服务认证壳 Dubbo 3 消费端非入侵式装配配置：
 * 以无状态 {@code @Bean + @DubboReference} 工厂方法将 5 个系统域远端契约注册为标准 Spring Bean，
 * 遵守零字段注入红线，并可通过 {@code ateng.solid.cloud.dubbo.consumer-enabled=false} 关闭以支持离线切片测试。
 *
 * @author Ateng
 * @since 2026-11-29
 */
@Configuration(proxyBeanMethods = false)
@ConditionalOnProperty(
        prefix = "ateng.solid.cloud.dubbo",
        name = "consumer-enabled",
        havingValue = "true",
        matchIfMissing = true
)
public class CloudAuthDubboReferenceConfiguration {

    /**
     * 注册系统用户远程服务消费端 Bean。
     *
     * @return {@link RemoteUserService} Dubbo 引用 Bean
     */
    @Bean
    @DubboReference(check = false)
    public ReferenceBean<RemoteUserService> remoteUserServiceReferenceBean() {
        return new ReferenceBean<>();
    }

    /**
     * 注册系统租户远程服务消费端 Bean。
     *
     * @return {@link RemoteTenantService} Dubbo 引用 Bean
     */
    @Bean
    @DubboReference(check = false)
    public ReferenceBean<RemoteTenantService> remoteTenantServiceReferenceBean() {
        return new ReferenceBean<>();
    }

    /**
     * 注册系统权限与路由远程服务消费端 Bean。
     *
     * @return {@link RemotePermissionService} Dubbo 引用 Bean
     */
    @Bean
    @DubboReference(check = false)
    public ReferenceBean<RemotePermissionService> remotePermissionServiceReferenceBean() {
        return new ReferenceBean<>();
    }

    /**
     * 注册系统审计远程服务消费端 Bean（显式声明 3 秒短超时与零重试，防非核心日志拖垮认证线程）。
     *
     * @return {@link RemoteAuditLogService} Dubbo 引用 Bean
     */
    @Bean
    @DubboReference(check = false, timeout = 3000, retries = 0)
    public ReferenceBean<RemoteAuditLogService> remoteAuditLogServiceReferenceBean() {
        return new ReferenceBean<>();
    }

    /**
     * 注册系统扩展能力探测远程服务消费端 Bean（显式声明 3 秒短超时与零重试，配合 Fail-Open 降级保护登录链路）。
     *
     * @return {@link RemoteExtensionService} Dubbo 引用 Bean
     */
    @Bean
    @DubboReference(check = false, timeout = 3000, retries = 0)
    public ReferenceBean<RemoteExtensionService> remoteExtensionServiceReferenceBean() {
        return new ReferenceBean<>();
    }
}
