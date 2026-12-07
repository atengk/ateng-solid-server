package io.github.atengk.solid.ext.auth.otp.autoconfigure;

import io.github.atengk.boot.mail.template.MailTemplate;
import io.github.atengk.boot.sms.properties.SmsProperties;
import io.github.atengk.boot.sms.template.SmsTemplate;
import io.github.atengk.solid.common.spi.auth.AuthKernelSupport;
import io.github.atengk.solid.common.spi.extension.SolidExtensionDescriptor;
import io.github.atengk.solid.ext.auth.otp.controller.ExtAuthOtpController;
import io.github.atengk.solid.ext.auth.otp.exception.ExtAuthOtpExceptionCustomizer;
import io.github.atengk.solid.ext.auth.otp.grant.EmailOtpAuthGrantHandler;
import io.github.atengk.solid.ext.auth.otp.grant.SmsOtpAuthGrantHandler;
import io.github.atengk.solid.ext.auth.otp.guard.ExtAuthOtpProdFailFastGuard;
import io.github.atengk.solid.ext.auth.otp.properties.SolidExtAuthOtpProperties;
import io.github.atengk.solid.ext.auth.otp.sender.EmailOtpChannelSender;
import io.github.atengk.solid.ext.auth.otp.sender.OtpChannelSender;
import io.github.atengk.solid.ext.auth.otp.sender.SmsOtpChannelSender;
import io.github.atengk.solid.ext.auth.otp.service.ExtAuthOtpService;
import io.github.atengk.solid.ext.auth.otp.store.InMemoryOtpCodeStore;
import io.github.atengk.solid.ext.auth.otp.store.OtpCodeStore;
import io.github.atengk.solid.ext.auth.otp.store.RedisOtpCodeStore;
import io.github.atengk.solid.system.api.service.RemotePermissionService;
import io.github.atengk.solid.system.api.service.RemoteUserService;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.ListableBeanFactory;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.AnyNestedCondition;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Conditional;
import org.springframework.context.annotation.Import;
import org.springframework.core.env.Environment;
import org.springframework.util.ClassUtils;

import java.time.Clock;
import java.util.Map;

/**
 * 双通道验证码登录扩展模块（{@code ext-auth-otp}）自动装配入口：
 * <ul>
 *   <li>严格受 {@code ateng.solid.ext.auth-otp.enabled=true} 守卫；关闭时零组件装配；</li>
 *   <li>仅当至少启用一个子通道（短信或邮箱）时注册登录前 {@link SolidExtensionDescriptor}；</li>
 *   <li>按容器中是否存在 {@code StringRedisTemplate} 决定采用 Redis Lua 分布式存储或单机有界内存降级存储。</li>
 * </ul>
 *
 * @author Ateng
 * @since 2026-12-07
 */
@Slf4j
@AutoConfiguration(afterName = {
        "org.springframework.boot.autoconfigure.data.redis.RedisAutoConfiguration",
        "io.github.atengk.boot.sms.config.AtengSmsAutoConfiguration",
        "io.github.atengk.boot.mail.autoconfigure.AtengMailAutoConfiguration"
})
@EnableConfigurationProperties(SolidExtAuthOtpProperties.class)
@ConditionalOnProperty(prefix = "ateng.solid.ext.auth-otp", name = "enabled", havingValue = "true")
@Import(ExtAuthOtpController.class)
public class ExtAuthOtpAutoConfiguration {

    /**
     * 扩展唯一标识
     */
    public static final String EXTENSION_ID = "auth-otp";

    private static final String STRING_REDIS_TEMPLATE_CLASS =
            "org.springframework.data.redis.core.StringRedisTemplate";

    /**
     * 注册登录前扩展描述符：仅当 {@code sms.enabled=true} 或 {@code email.enabled=true} 时暴露极简只读元数据。
     *
     * @param otpProperties 验证码扩展配置属性
     * @return 登录前公开扩展描述符
     */
    @Bean
    @ConditionalOnMissingBean(name = "extAuthOtpDescriptor")
    @Conditional(AnyOtpChannelEnabledCondition.class)
    public SolidExtensionDescriptor extAuthOtpDescriptor(SolidExtAuthOtpProperties otpProperties) {
        return new SolidExtensionDescriptor() {
            @Override
            public String getExtensionId() {
                return EXTENSION_ID;
            }

            @Override
            public boolean exposeBeforeLogin() {
                return true;
            }

            @Override
            public Map<String, Object> getBeforeLoginMetadata() {
                return Map.of(
                        "smsEnabled", otpProperties.getSms().isEnabled(),
                        "emailEnabled", otpProperties.getEmail().isEnabled(),
                        "resendCooldownSeconds", otpProperties.getResendCooldownSeconds(),
                        "codeLength", otpProperties.getCodeLength()
                );
            }

            @Override
            public boolean isMonolithOnlyForFrontend() {
                return false;
            }

            @Override
            public boolean isTenantPackageGated() {
                return false;
            }
        };
    }

    /**
     * 注册验证码冷却异常定制器（{@code 112005 -> Result<OtpCooldownDetailVO>}）。
     *
     * @return 异常定制器
     */
    @Bean
    @ConditionalOnMissingBean
    public ExtAuthOtpExceptionCustomizer extAuthOtpExceptionCustomizer() {
        return new ExtAuthOtpExceptionCustomizer();
    }

    /**
     * 注册短信验证码通道发送适配器（弱注入 {@link SmsTemplate}）。
     *
     * @param smsTemplateProvider 短信发送模板提供器
     * @param otpProperties       扩展配置属性
     * @return 短信发送适配器
     */
    @Bean
    @ConditionalOnMissingBean
    public SmsOtpChannelSender smsOtpChannelSender(
            ObjectProvider<SmsTemplate> smsTemplateProvider,
            SolidExtAuthOtpProperties otpProperties
    ) {
        return new SmsOtpChannelSender(smsTemplateProvider, otpProperties);
    }

    /**
     * 注册邮箱验证码通道发送适配器（弱注入 {@link MailTemplate}）。
     *
     * @param mailTemplateProvider 邮件发送模板提供器
     * @param otpProperties        扩展配置属性
     * @param environment          Spring 运行环境
     * @return 邮箱发送适配器
     */
    @Bean
    @ConditionalOnMissingBean
    public EmailOtpChannelSender emailOtpChannelSender(
            ObjectProvider<MailTemplate> mailTemplateProvider,
            SolidExtAuthOtpProperties otpProperties,
            Environment environment
    ) {
        return new EmailOtpChannelSender(mailTemplateProvider, otpProperties, environment);
    }

    /**
     * 注册双通道验证码发送编排核心服务。
     *
     * @param otpProperties      扩展配置属性
     * @param authKernelSupport  认证内核支撑 SPI
     * @param remoteUserService  用户定界远程契约
     * @param otpCodeStore       三维验证码存储
     * @param sendersProvider    通道发送器集合提供器
     * @return 验证码发送服务
     */
    @Bean
    @ConditionalOnMissingBean
    public ExtAuthOtpService extAuthOtpService(
            SolidExtAuthOtpProperties otpProperties,
            AuthKernelSupport authKernelSupport,
            RemoteUserService remoteUserService,
            OtpCodeStore otpCodeStore,
            ObjectProvider<OtpChannelSender> sendersProvider
    ) {
        return new ExtAuthOtpService(
                otpProperties,
                authKernelSupport,
                remoteUserService,
                otpCodeStore,
                sendersProvider.orderedStream().toList()
        );
    }

    /**
     * 仅在开启短信子通道时注册 {@code grantType = "sms"} 授权策略处理器。
     *
     * @param authKernelSupport       认证内核支撑 SPI
     * @param otpCodeStore            三维验证码存储
     * @param remoteUserService       用户定界远程契约
     * @param remotePermissionService 角色权限远程契约
     * @return 短信验证码授权处理器
     */
    @Bean
    @ConditionalOnMissingBean
    @ConditionalOnProperty(prefix = "ateng.solid.ext.auth-otp.sms", name = "enabled", havingValue = "true")
    public SmsOtpAuthGrantHandler smsOtpAuthGrantHandler(
            AuthKernelSupport authKernelSupport,
            OtpCodeStore otpCodeStore,
            RemoteUserService remoteUserService,
            RemotePermissionService remotePermissionService
    ) {
        return new SmsOtpAuthGrantHandler(
                authKernelSupport, otpCodeStore, remoteUserService, remotePermissionService
        );
    }

    /**
     * 仅在开启邮箱子通道时注册 {@code grantType = "email"} 授权策略处理器。
     *
     * @param authKernelSupport       认证内核支撑 SPI
     * @param otpCodeStore            三维验证码存储
     * @param remoteUserService       用户定界远程契约
     * @param remotePermissionService 角色权限远程契约
     * @return 邮箱验证码授权处理器
     */
    @Bean
    @ConditionalOnMissingBean
    @ConditionalOnProperty(prefix = "ateng.solid.ext.auth-otp.email", name = "enabled", havingValue = "true")
    public EmailOtpAuthGrantHandler emailOtpAuthGrantHandler(
            AuthKernelSupport authKernelSupport,
            OtpCodeStore otpCodeStore,
            RemoteUserService remoteUserService,
            RemotePermissionService remotePermissionService
    ) {
        return new EmailOtpAuthGrantHandler(
                authKernelSupport, otpCodeStore, remoteUserService, remotePermissionService
        );
    }

    /**
     * 注册生产环境启动期 6 项 Fail-Fast 防呆检查守卫。
     *
     * @param otpProperties         扩展配置属性
     * @param environment           Spring 运行环境
     * @param beanFactory           容器 Bean 工厂
     * @param smsTemplateProvider   短信发送模板提供器
     * @param smsPropertiesProvider 短信配置属性提供器
     * @param mailTemplateProvider  邮件发送模板提供器
     * @return 生产防呆守卫
     */
    @Bean
    @ConditionalOnMissingBean
    public ExtAuthOtpProdFailFastGuard extAuthOtpProdFailFastGuard(
            SolidExtAuthOtpProperties otpProperties,
            Environment environment,
            ListableBeanFactory beanFactory,
            ObjectProvider<SmsTemplate> smsTemplateProvider,
            ObjectProvider<SmsProperties> smsPropertiesProvider,
            ObjectProvider<MailTemplate> mailTemplateProvider
    ) {
        return new ExtAuthOtpProdFailFastGuard(
                otpProperties,
                environment,
                beanFactory,
                smsTemplateProvider,
                smsPropertiesProvider,
                mailTemplateProvider
        );
    }

    /**
     * 注册三维一次性验证码存储（在 Bean 实例化阶段延迟探测 {@code StringRedisTemplate}，
     * 避免主启动类 {@code @ComponentScan} 提前解析 {@code @ConditionalOnBean} 导致误降级内存存储）。
     *
     * @param beanFactory   容器 Bean 工厂
     * @param clockProvider 时钟提供器
     * @return 分布式 Redis Lua 存储或非生产单机有界内存降级存储
     */
    @Bean
    @ConditionalOnMissingBean(OtpCodeStore.class)
    public OtpCodeStore otpCodeStore(
            ListableBeanFactory beanFactory,
            ObjectProvider<Clock> clockProvider
    ) {
        if (ClassUtils.isPresent(STRING_REDIS_TEMPLATE_CLASS, ExtAuthOtpAutoConfiguration.class.getClassLoader())) {
            OtpCodeStore redisStore = RedisOtpStoreFactory.createIfAvailable(beanFactory);
            if (redisStore != null) {
                log.info("ext-auth-otp 检测到 StringRedisTemplate，已激活分布式 Redis Lua 验证码存储 (RedisOtpCodeStore)");
                return redisStore;
            }
        }
        log.warn("ext-auth-otp 未检测到 StringRedisTemplate，已降级为单机有界内存存储 (InMemoryOtpCodeStore)");
        return new InMemoryOtpCodeStore(clockProvider.getIfAvailable(Clock::systemUTC));
    }

    private static final class RedisOtpStoreFactory {

        private static OtpCodeStore createIfAvailable(ListableBeanFactory beanFactory) {
            org.springframework.data.redis.core.StringRedisTemplate template =
                    beanFactory.getBeanProvider(org.springframework.data.redis.core.StringRedisTemplate.class)
                            .getIfAvailable();
            return template != null ? new RedisOtpCodeStore(template) : null;
        }
    }

    /**
     * 判断短信或邮箱子通道是否至少开启其一。
     */
    static final class AnyOtpChannelEnabledCondition extends AnyNestedCondition {

        AnyOtpChannelEnabledCondition() {
            super(ConfigurationPhase.REGISTER_BEAN);
        }

        @ConditionalOnProperty(prefix = "ateng.solid.ext.auth-otp.sms", name = "enabled", havingValue = "true")
        static class SmsEnabled {
        }

        @ConditionalOnProperty(prefix = "ateng.solid.ext.auth-otp.email", name = "enabled", havingValue = "true")
        static class EmailEnabled {
        }
    }
}
