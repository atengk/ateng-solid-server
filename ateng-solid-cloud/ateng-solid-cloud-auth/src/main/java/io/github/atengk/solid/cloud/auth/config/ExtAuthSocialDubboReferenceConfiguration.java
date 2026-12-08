package io.github.atengk.solid.cloud.auth.config;

import io.github.atengk.solid.ext.auth.social.api.service.RemoteSocialBindingService;
import org.apache.dubbo.config.annotation.DubboReference;
import org.apache.dubbo.config.spring.ReferenceBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnClass;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/**
 * {@code ext-auth-social} 微服务认证壳 Dubbo 3 消费端可裁剪薄桥接配置：
 * 以无状态 {@code @Bean + @DubboReference} 工厂方法向认证切片暴露 {@link RemoteSocialBindingService}，
 * 严禁使用字段注入并遵守 {@code consumer-enabled=false} 离线隔离开关。
 *
 * @author Ateng
 * @since 2026-12-08
 */
@Configuration(proxyBeanMethods = false)
@ConditionalOnClass(RemoteSocialBindingService.class)
@ConditionalOnProperty(
        prefix = "ateng.solid.cloud.dubbo",
        name = "consumer-enabled",
        havingValue = "true",
        matchIfMissing = true
)
public class ExtAuthSocialDubboReferenceConfiguration {

    /**
     * 注册社交账号绑定远程服务消费端 Bean（3 秒短超时、零重试防认证线程阻塞）。
     *
     * @return {@link RemoteSocialBindingService} Dubbo 引用 Bean
     */
    @Bean
    @DubboReference(check = false, timeout = 3000, retries = 0)
    public ReferenceBean<RemoteSocialBindingService> remoteSocialBindingServiceReferenceBean() {
        return new ReferenceBean<>();
    }
}
