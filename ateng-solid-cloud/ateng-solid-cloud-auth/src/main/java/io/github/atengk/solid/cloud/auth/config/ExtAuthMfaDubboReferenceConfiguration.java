package io.github.atengk.solid.cloud.auth.config;

import io.github.atengk.solid.ext.auth.mfa.api.service.RemoteMfaCredentialService;
import org.apache.dubbo.config.annotation.DubboReference;
import org.apache.dubbo.config.spring.ReferenceBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnClass;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/**
 * {@code ext-auth-mfa} 微服务认证壳 Dubbo 3 消费端可裁剪薄桥接配置：
 * 以无状态 {@code @Bean + @DubboReference} 工厂方法向认证切片暴露 {@link RemoteMfaCredentialService}，
 * 严禁使用字段注入并遵守 {@code consumer-enabled=false} 离线隔离开关。
 *
 * @author Ateng
 * @since 2026-12-11
 */
@Configuration(proxyBeanMethods = false)
@ConditionalOnClass(RemoteMfaCredentialService.class)
@ConditionalOnProperty(
        prefix = "ateng.solid.cloud.dubbo",
        name = "consumer-enabled",
        havingValue = "true",
        matchIfMissing = true
)
public class ExtAuthMfaDubboReferenceConfiguration {

    /**
     * 注册 MFA 凭据校验与激活远程服务消费端 Bean（3 秒短超时、零重试防认证线程阻塞）。
     *
     * @return {@link RemoteMfaCredentialService} Dubbo 引用 Bean
     */
    @Bean
    @DubboReference(check = false, timeout = 3000, retries = 0)
    public ReferenceBean<RemoteMfaCredentialService> remoteMfaCredentialServiceReferenceBean() {
        return new ReferenceBean<>();
    }
}
