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
import org.springframework.beans.factory.ListableBeanFactory;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnClass;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Import;
import org.springframework.core.env.Environment;
import org.springframework.data.redis.core.StringRedisTemplate;

/**
 * {@code ext-member-auth} 无库无密钥认证切片自动装配入口：
 * 仅在 {@code ateng.solid.ext.member.enabled=true} 时挂载 {@code /app/auth/**} 控制器、
 * 短信验证码存储与生产熔断守卫，不注册 {@code SolidExtensionDescriptor}（由 {@code ext-member-storage} 唯一注册）。
 *
 * @author Ateng
 * @since 2026-12-24
 */
@AutoConfiguration
@ConditionalOnProperty(prefix = "ateng.solid.ext.member", name = "enabled", havingValue = "true")
@EnableConfigurationProperties(SolidExtMemberProperties.class)
@Import(MemberAuthController.class)
public class ExtMemberAuthAutoConfiguration {

    @Configuration(proxyBeanMethods = false)
    @ConditionalOnClass(StringRedisTemplate.class)
    static class RedisOtpStoreConfiguration {

        @Bean
        @ConditionalOnBean(StringRedisTemplate.class)
        @ConditionalOnMissingBean(MemberSmsOtpStore.class)
        public MemberSmsOtpStore redisMemberSmsOtpStore(StringRedisTemplate stringRedisTemplate) {
            return new RedisMemberSmsOtpStore(stringRedisTemplate);
        }
    }

    @Bean
    @ConditionalOnMissingBean(MemberSmsOtpStore.class)
    public MemberSmsOtpStore inMemoryMemberSmsOtpStore(SolidExtMemberProperties properties) {
        return new InMemoryMemberSmsOtpStore(properties.getSms().getInMemoryMaxEntries());
    }

    @Configuration(proxyBeanMethods = false)
    @ConditionalOnClass(SmsTemplate.class)
    static class SmsTemplateSenderConfiguration {

        @Bean
        @ConditionalOnBean(SmsTemplate.class)
        @ConditionalOnMissingBean(MemberSmsSender.class)
        public MemberSmsSender atengSmsTemplateMemberSmsSender(SmsTemplate smsTemplate) {
            return new AtengSmsTemplateMemberSmsSender(smsTemplate);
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
