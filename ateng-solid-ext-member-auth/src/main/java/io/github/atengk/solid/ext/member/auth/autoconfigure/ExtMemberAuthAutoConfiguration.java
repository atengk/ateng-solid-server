package io.github.atengk.solid.ext.member.auth.autoconfigure;

import io.github.atengk.boot.sms.template.SmsTemplate;
import io.github.atengk.solid.ext.member.api.properties.SolidExtMemberProperties;
import io.github.atengk.solid.ext.member.api.service.RemoteMemberAuthService;
import io.github.atengk.solid.ext.member.api.store.MemberSmsOtpStore;
import io.github.atengk.solid.ext.member.auth.controller.MemberAuthController;
import io.github.atengk.solid.ext.member.auth.guard.ExtMemberAuthProdFailFastGuard;
import io.github.atengk.solid.ext.member.auth.sender.AtengSmsTemplateMemberSmsSender;
import io.github.atengk.solid.ext.member.auth.sender.MemberSmsSender;
import io.github.atengk.solid.ext.member.auth.service.MemberSessionService;
import io.github.atengk.solid.ext.member.auth.service.MemberSmsAuthService;
import io.github.atengk.solid.ext.member.auth.store.InMemoryMemberSmsOtpStore;
import io.github.atengk.solid.ext.member.auth.store.RedisMemberSmsOtpStore;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.ListableBeanFactory;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnClass;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Import;
import org.springframework.core.env.Environment;
import org.springframework.util.ClassUtils;

/**
 * {@code ext-member-auth} 无库无密钥认证切片自动装配入口：
 * 仅在 {@code ateng.solid.ext.member.enabled=true} 时挂载 {@code /app/auth/**} 控制器、
 * 短信验证码存储与生产熔断守卫，不注册 {@code SolidExtensionDescriptor}（由 {@code ext-member-storage} 唯一注册）。
 *
 * @author Ateng
 * @since 2026-12-24
 */
@Slf4j
@AutoConfiguration(afterName = {
        "org.springframework.boot.autoconfigure.data.redis.RedisAutoConfiguration",
        "io.github.atengk.boot.sms.config.AtengSmsAutoConfiguration"
})
@ConditionalOnProperty(prefix = "ateng.solid.ext.member", name = "enabled", havingValue = "true")
@EnableConfigurationProperties(SolidExtMemberProperties.class)
@Import(MemberAuthController.class)
public class ExtMemberAuthAutoConfiguration {

    private static final String STRING_REDIS_TEMPLATE_CLASS =
            "org.springframework.data.redis.core.StringRedisTemplate";

    /**
     * 在 Bean 实例化阶段延迟探测 {@code StringRedisTemplate}，
     * 避免单体 {@code @ComponentScan} 提前解析 {@code @ConditionalOnBean} 导致误降级内存存储。
     *
     * @param beanFactory 容器 Bean 工厂
     * @param properties  会员扩展配置属性
     * @return Redis 分布式验证码存储或单机有界内存降级存储
     */
    @Bean
    @ConditionalOnMissingBean(MemberSmsOtpStore.class)
    public MemberSmsOtpStore memberSmsOtpStore(
            ListableBeanFactory beanFactory,
            SolidExtMemberProperties properties
    ) {
        if (ClassUtils.isPresent(STRING_REDIS_TEMPLATE_CLASS, ExtMemberAuthAutoConfiguration.class.getClassLoader())) {
            MemberSmsOtpStore redisStore = RedisOtpStoreFactory.createIfAvailable(beanFactory);
            if (redisStore != null) {
                log.info("ext-member-auth 检测到 StringRedisTemplate，已激活分布式 Redis 验证码存储 (RedisMemberSmsOtpStore)");
                return redisStore;
            }
        }
        log.warn("ext-member-auth 未检测到 StringRedisTemplate，已降级为单机有界内存存储 (InMemoryMemberSmsOtpStore)");
        return new InMemoryMemberSmsOtpStore(properties.getSms().getInMemoryMaxEntries());
    }

    private static final class RedisOtpStoreFactory {

        private static MemberSmsOtpStore createIfAvailable(ListableBeanFactory beanFactory) {
            org.springframework.data.redis.core.StringRedisTemplate template =
                    beanFactory.getBeanProvider(org.springframework.data.redis.core.StringRedisTemplate.class)
                            .getIfAvailable();
            return template != null ? new RedisMemberSmsOtpStore(template) : null;
        }
    }

    @Configuration(proxyBeanMethods = false)
    @ConditionalOnClass(SmsTemplate.class)
    static class SmsTemplateSenderConfiguration {

        @Bean
        @ConditionalOnMissingBean(MemberSmsSender.class)
        public MemberSmsSender atengSmsTemplateMemberSmsSender(ObjectProvider<SmsTemplate> smsTemplateProvider) {
            return new AtengSmsTemplateMemberSmsSender(smsTemplateProvider);
        }
    }

    @Bean
    @ConditionalOnMissingBean
    public MemberSessionService memberSessionService(SolidExtMemberProperties properties) {
        return new MemberSessionService(properties);
    }

    @Bean
    @ConditionalOnMissingBean
    public MemberSmsAuthService memberSmsAuthService(
            SolidExtMemberProperties properties,
            Environment environment,
            MemberSmsOtpStore otpStore,
            ObjectProvider<MemberSmsSender> smsSenderProvider,
            RemoteMemberAuthService remoteMemberAuthService,
            MemberSessionService memberSessionService
    ) {
        return new MemberSmsAuthService(
                properties,
                environment,
                otpStore,
                smsSenderProvider,
                remoteMemberAuthService,
                memberSessionService
        );
    }

    @Bean
    @ConditionalOnMissingBean
    public ExtMemberAuthProdFailFastGuard extMemberAuthProdFailFastGuard(
            SolidExtMemberProperties properties,
            Environment environment,
            ListableBeanFactory beanFactory,
            ObjectProvider<MemberSmsOtpStore> otpStoreProvider
    ) {
        return new ExtMemberAuthProdFailFastGuard(properties, environment, beanFactory, otpStoreProvider);
    }
}
