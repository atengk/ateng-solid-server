package io.github.atengk.solid.ext.auth.mfa.auth.autoconfigure;

import io.github.atengk.boot.mfa.properties.MfaProperties;
import io.github.atengk.boot.mfa.template.MfaTemplate;
import io.github.atengk.solid.common.spi.auth.AuthKernelSupport;
import io.github.atengk.solid.common.spi.extension.SolidExtensionDescriptor;
import io.github.atengk.solid.ext.auth.mfa.api.enums.MfaEnforcePolicy;
import io.github.atengk.solid.ext.auth.mfa.api.properties.SolidExtAuthMfaProperties;
import io.github.atengk.solid.ext.auth.mfa.api.service.RemoteMfaCredentialService;
import io.github.atengk.solid.ext.auth.mfa.auth.controller.ExtAuthMfaSetupController;
import io.github.atengk.solid.ext.auth.mfa.auth.evaluator.MfaAuthChallengeEvaluator;
import io.github.atengk.solid.ext.auth.mfa.auth.grant.MfaAuthGrantHandler;
import io.github.atengk.solid.ext.auth.mfa.auth.guard.ExtAuthMfaAuthProdFailFastGuard;
import io.github.atengk.solid.ext.auth.mfa.auth.service.ExtAuthMfaSetupService;
import io.github.atengk.solid.ext.auth.mfa.auth.store.MfaChallengeStore;
import org.springframework.beans.factory.ListableBeanFactory;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.core.env.Environment;
import org.springframework.data.redis.core.StringRedisTemplate;

import java.util.Map;

/**
 * {@code ext-auth-mfa-auth} 无库多因素认证协议切片自动装配入口：
 * <ul>
 *   <li>严格受 {@code ateng.solid.ext.auth-mfa.enabled=true} 守卫，关闭态零 Bean 注入与零配置暴露；</li>
 *   <li>开启后在单体壳（{@code bootstrap}）与微服务无库认证壳（{@code cloud-auth}）中对称注册挑战存储、挑战评估 SPI、
 *       二阶段 {@code mfa} 授权策略、强制首绑端点及登录前扩展能力描述符（{@code auth-mfa}）。</li>
 * </ul>
 *
 * @author Ateng
 * @since 2026-12-11
 */
@AutoConfiguration(afterName = {
        "org.springframework.boot.autoconfigure.data.redis.RedisAutoConfiguration",
        "io.github.atengk.boot.mfa.autoconfigure.AtengMfaAutoConfiguration"
})
@ConditionalOnProperty(prefix = "ateng.solid.ext.auth-mfa", name = "enabled", havingValue = "true")
@EnableConfigurationProperties(SolidExtAuthMfaProperties.class)
@Import(ExtAuthMfaSetupController.class)
public class ExtAuthMfaAuthAutoConfiguration {

    /**
     * 扩展唯一标识
     */
    public static final String EXTENSION_ID = "auth-mfa";

    private static final int DEFAULT_TOTP_DIGITS = 6;
    private static final int DEFAULT_TOTP_PERIOD_SECONDS = 30;

    /**
     * 注册登录前公开 MFA 扩展能力描述符（严禁暴露密钥、恢复码配置或内部策略细节；
     * 固定不按租户套餐门控，防止与全局强制策略发生死锁）。
     *
     * @param mfaProperties         MFA 扩展配置属性
     * @param bootMfaPropsProvider  底座 TOTP 参数可选提供器
     * @return 登录前公开扩展描述符
     */
    @Bean
    @ConditionalOnMissingBean(name = "extAuthMfaDescriptor")
    public SolidExtensionDescriptor extAuthMfaDescriptor(
            SolidExtAuthMfaProperties mfaProperties,
            ObjectProvider<MfaProperties> bootMfaPropsProvider
    ) {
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
                MfaEnforcePolicy policy = mfaProperties.getEnforcePolicy() != null
                        ? mfaProperties.getEnforcePolicy()
                        : MfaEnforcePolicy.OPTIONAL;
                MfaProperties bootProps = bootMfaPropsProvider.getIfAvailable();
                int digits = bootProps != null && bootProps.getTotp() != null
                        ? bootProps.getTotp().getDigits()
                        : DEFAULT_TOTP_DIGITS;
                int periodSeconds = bootProps != null
                        && bootProps.getTotp() != null
                        && bootProps.getTotp().getPeriod() != null
                        ? (int) bootProps.getTotp().getPeriod().getSeconds()
                        : DEFAULT_TOTP_PERIOD_SECONDS;
                return Map.of(
                        "enforcePolicy", policy.getCode(),
                        "totpDigits", digits,
                        "totpPeriodSeconds", periodSeconds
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
     * 注册二阶段 MFA 挑战令牌与首绑暂存密钥存储。
     *
     * @param redisTemplateProvider Redis 字符串模板可选提供者
     * @param mfaProperties         MFA 扩展配置属性
     * @return 二阶段挑战存储
     */
    @Bean
    @ConditionalOnMissingBean
    public MfaChallengeStore mfaChallengeStore(
            ObjectProvider<StringRedisTemplate> redisTemplateProvider,
            SolidExtAuthMfaProperties mfaProperties
    ) {
        return new MfaChallengeStore(redisTemplateProvider, mfaProperties);
    }

    /**
     * 注册主登录后二阶段 MFA 认证挑战评估器。
     *
     * @param mfaProperties                      MFA 扩展配置属性
     * @param authKernelSupport                  认证内核支撑 SPI
     * @param challengeStore                     二阶段挑战存储
     * @param remoteMfaCredentialServiceProvider MFA 凭据持久化远程服务可选提供器
     * @return 二阶段挑战评估器
     */
    @Bean
    @ConditionalOnMissingBean
    public MfaAuthChallengeEvaluator mfaAuthChallengeEvaluator(
            SolidExtAuthMfaProperties mfaProperties,
            AuthKernelSupport authKernelSupport,
            MfaChallengeStore challengeStore,
            ObjectProvider<RemoteMfaCredentialService> remoteMfaCredentialServiceProvider
    ) {
        return new MfaAuthChallengeEvaluator(
                mfaProperties,
                authKernelSupport,
                challengeStore,
                remoteMfaCredentialServiceProvider
        );
    }

    /**
     * 注册二阶段 {@code grantType = "mfa"} 授权策略处理器。
     *
     * @param authKernelSupport                  认证内核支撑 SPI
     * @param challengeStore                     二阶段挑战存储
     * @param remoteMfaCredentialServiceProvider MFA 凭据持久化远程服务可选提供器
     * @return MFA 二阶段授权处理器
     */
    @Bean
    @ConditionalOnMissingBean
    public MfaAuthGrantHandler mfaAuthGrantHandler(
            AuthKernelSupport authKernelSupport,
            MfaChallengeStore challengeStore,
            ObjectProvider<RemoteMfaCredentialService> remoteMfaCredentialServiceProvider
    ) {
        return new MfaAuthGrantHandler(
                authKernelSupport,
                challengeStore,
                remoteMfaCredentialServiceProvider
        );
    }

    /**
     * 注册强制首绑 MFA 幂等开户初始化服务。
     *
     * @param mfaProperties       MFA 扩展配置属性
     * @param authKernelSupport   认证内核支撑 SPI
     * @param challengeStore      二阶段挑战存储
     * @param mfaTemplateProvider 底座 MFA 门面可选提供器
     * @return 强制首绑初始化服务
     */
    @Bean
    @ConditionalOnMissingBean
    public ExtAuthMfaSetupService extAuthMfaSetupService(
            SolidExtAuthMfaProperties mfaProperties,
            AuthKernelSupport authKernelSupport,
            MfaChallengeStore challengeStore,
            ObjectProvider<MfaTemplate> mfaTemplateProvider
    ) {
        return new ExtAuthMfaSetupService(
                mfaProperties,
                authKernelSupport,
                challengeStore,
                mfaTemplateProvider
        );
    }

    /**
     * 注册生产环境启动期认证切片 Fail-Fast 防呆守卫。
     *
     * @param mfaProperties       MFA 扩展配置属性
     * @param environment         当前 Spring 环境
     * @param beanFactory         容器 Bean 工厂
     * @param mfaTemplateProvider 底座 MFA 门面可选提供器
     * @return 生产守卫
     */
    @Bean
    @ConditionalOnMissingBean
    public ExtAuthMfaAuthProdFailFastGuard extAuthMfaAuthProdFailFastGuard(
            SolidExtAuthMfaProperties mfaProperties,
            Environment environment,
            ListableBeanFactory beanFactory,
            ObjectProvider<MfaTemplate> mfaTemplateProvider
    ) {
        return new ExtAuthMfaAuthProdFailFastGuard(
                mfaProperties,
                environment,
                beanFactory,
                mfaTemplateProvider
        );
    }
}
