package io.github.atengk.solid.ext.message.autoconfigure;

import io.github.atengk.boot.flyway.spi.FlywayModuleRegistration;
import io.github.atengk.boot.notification.template.NotificationOperations;
import io.github.atengk.solid.common.properties.SolidTenantProperties;
import io.github.atengk.solid.common.spi.extension.ExtensionFlywayConventions;
import io.github.atengk.solid.common.spi.extension.SolidExtensionDescriptor;
import io.github.atengk.solid.ext.message.controller.MessageChannelController;
import io.github.atengk.solid.ext.message.controller.MessageTemplateController;
import io.github.atengk.solid.ext.message.mapper.ExtMessageChannelMapper;
import io.github.atengk.solid.ext.message.mapper.ExtMessageLogMapper;
import io.github.atengk.solid.ext.message.mapper.ExtMessageTemplateMapper;
import io.github.atengk.solid.ext.message.properties.SolidExtMessageProperties;
import io.github.atengk.solid.ext.message.service.MessageChannelService;
import io.github.atengk.solid.ext.message.service.MessageTemplateService;
import io.github.atengk.solid.ext.message.support.MailChannelClient;
import io.github.atengk.solid.ext.message.support.MailChannelFoundationAdapter;
import io.github.atengk.solid.ext.message.support.MessageChannelCodec;
import io.github.atengk.solid.ext.message.support.MessageChannelEvictPublisher;
import io.github.atengk.solid.ext.message.support.MessageTemplateRenderEngine;
import io.github.atengk.solid.ext.message.support.MessageWebhookSecurityGuard;
import io.github.atengk.solid.ext.message.support.SmsChannelClient;
import io.github.atengk.solid.ext.message.support.SmsChannelFoundationAdapter;
import org.mybatis.spring.annotation.MapperScan;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnClass;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Import;
import org.springframework.core.env.Environment;

import java.time.Clock;

/**
 * {@code ext-message} 多通道消息模板与触达中心扩展自动装配入口。
 * <p>
 * 仅在 {@code ateng.solid.ext.message.enabled=true} 时激活，同源装配至单体（{@code bootstrap}）
 * 与微服务系统壳（{@code cloud-system}），按规范顺位 {@code 170} 注册双库独立 Flyway 迁移与能力描述符。
 * </p>
 *
 * @author Ateng
 * @since 2026-12-13
 */
@AutoConfiguration(
        beforeName = "io.github.atengk.solid.common.autoconfigure.MessageCommonAutoConfiguration",
        afterName = {
                "com.baomidou.mybatisplus.autoconfigure.MybatisPlusAutoConfiguration",
                "io.github.atengk.boot.sms.config.AtengSmsAutoConfiguration",
                "io.github.atengk.boot.mail.autoconfigure.AtengMailAutoConfiguration",
                "io.github.atengk.boot.notification.autoconfigure.AtengNotificationAutoConfiguration"
        }
)
@ConditionalOnProperty(prefix = "ateng.solid.ext.message", name = "enabled", havingValue = "true")
@EnableConfigurationProperties(SolidExtMessageProperties.class)
@MapperScan("io.github.atengk.solid.ext.message.mapper")
@Import({
        MessageChannelController.class,
        MessageTemplateController.class
})
public class ExtMessageAutoConfiguration {

    /**
     * 扩展唯一标识
     */
    public static final String EXTENSION_ID = "message";

    /**
     * 消息中心独立 Flyway 迁移执行顺位
     */
    public static final int MESSAGE_FLYWAY_ORDER = ExtensionFlywayConventions.DEFAULT_MODULE_ORDER + 70;

    /**
     * 注册消息中心同库双生态独立 Flyway 迁移模块（历史表自动免租户，3 张业务表受行级租户隔离）。
     *
     * @return {@link FlywayModuleRegistration}
     */
    @Bean
    @ConditionalOnClass(FlywayModuleRegistration.class)
    public FlywayModuleRegistration extMessageFlywayRegistration() {
        return FlywayModuleRegistration.builder(ExtensionFlywayConventions.moduleName(EXTENSION_ID))
                .locations(ExtensionFlywayConventions.migrationLocation(EXTENSION_ID))
                .table(ExtensionFlywayConventions.historyTableName(EXTENSION_ID))
                .baselineOnMigrate(true)
                .baselineVersion(ExtensionFlywayConventions.DEFAULT_BASELINE_VERSION)
                .order(MESSAGE_FLYWAY_ORDER)
                .build();
    }

    /**
     * 注册消息中心扩展能力描述符 Bean：登录前零暴露、支持双形态前端访问并受租户套餐门禁管控。
     *
     * @return {@link SolidExtensionDescriptor}
     */
    @Bean
    @ConditionalOnMissingBean(name = "extMessageDescriptor")
    public SolidExtensionDescriptor extMessageDescriptor() {
        return new SolidExtensionDescriptor() {
            @Override
            public String getExtensionId() {
                return EXTENSION_ID;
            }

            @Override
            public boolean exposeBeforeLogin() {
                return false;
            }

            @Override
            public boolean isMonolithOnlyForFrontend() {
                return false;
            }

            @Override
            public boolean isTenantPackageGated() {
                return true;
            }
        };
    }

    /**
     * 注册群机器人 Webhook 出站 SSRF 与官方域名白名单校验器。
     *
     * @param properties  消息中心配置属性
     * @param environment Spring 运行环境
     * @return {@link MessageWebhookSecurityGuard}
     */
    @Bean
    @ConditionalOnMissingBean
    public MessageWebhookSecurityGuard messageWebhookSecurityGuard(
            SolidExtMessageProperties properties,
            Environment environment
    ) {
        return new MessageWebhookSecurityGuard(properties, environment);
    }

    /**
     * 注册渠道双列配置编解码器与脱敏状态转换器。
     *
     * @param webhookSecurityGuard Webhook 安全守卫
     * @return {@link MessageChannelCodec}
     */
    @Bean
    @ConditionalOnMissingBean
    public MessageChannelCodec messageChannelCodec(MessageWebhookSecurityGuard webhookSecurityGuard) {
        return new MessageChannelCodec(webhookSecurityGuard);
    }

    /**
     * 注册防注入模板体裁校验与权威预览渲染引擎。
     *
     * @return {@link MessageTemplateRenderEngine}
     */
    @Bean
    @ConditionalOnMissingBean
    public MessageTemplateRenderEngine messageTemplateRenderEngine() {
        return new MessageTemplateRenderEngine();
    }

    /**
     * 注册渠道变更事务提交后热驱逐事件发布器。
     *
     * @param notificationOperationsProvider 协同通知门面提供器
     * @param smsChannelClientProvider       短信底座适配器提供器
     * @param mailChannelClientProvider      邮件底座适配器提供器
     * @return {@link MessageChannelEvictPublisher}
     */
    @Bean
    @ConditionalOnMissingBean
    public MessageChannelEvictPublisher messageChannelEvictPublisher(
            ObjectProvider<NotificationOperations> notificationOperationsProvider,
            ObjectProvider<SmsChannelClient> smsChannelClientProvider,
            ObjectProvider<MailChannelClient> mailChannelClientProvider
    ) {
        return new MessageChannelEvictPublisher(
                notificationOperationsProvider,
                smsChannelClientProvider,
                mailChannelClientProvider
        );
    }

    /**
     * 注册消息渠道全生命周期治理核心服务。
     *
     * @param extMessageChannelMapper        渠道表 Mapper
     * @param extMessageTemplateMapper       模板表 Mapper
     * @param extMessageLogMapper            台账表 Mapper
     * @param channelCodec                   渠道配置编解码器
     * @param evictPublisher                 集群热驱逐发布器
     * @param properties                     消息中心扩展配置
     * @param tenantPropertiesProvider       多租户配置提供器
     * @param notificationOperationsProvider 协同通知门面提供器
     * @param smsChannelClientProvider       短信底座适配器提供器
     * @param mailChannelClientProvider      邮件底座适配器提供器
     * @param clockProvider                  时钟提供器
     * @return {@link MessageChannelService}
     */
    @Bean
    @ConditionalOnMissingBean
    public MessageChannelService messageChannelService(
            ExtMessageChannelMapper extMessageChannelMapper,
            ExtMessageTemplateMapper extMessageTemplateMapper,
            ExtMessageLogMapper extMessageLogMapper,
            MessageChannelCodec channelCodec,
            MessageChannelEvictPublisher evictPublisher,
            SolidExtMessageProperties properties,
            ObjectProvider<SolidTenantProperties> tenantPropertiesProvider,
            ObjectProvider<NotificationOperations> notificationOperationsProvider,
            ObjectProvider<SmsChannelClient> smsChannelClientProvider,
            ObjectProvider<MailChannelClient> mailChannelClientProvider,
            ObjectProvider<Clock> clockProvider
    ) {
        return new MessageChannelService(
                extMessageChannelMapper,
                extMessageTemplateMapper,
                extMessageLogMapper,
                channelCodec,
                evictPublisher,
                properties,
                tenantPropertiesProvider,
                notificationOperationsProvider,
                smsChannelClientProvider,
                mailChannelClientProvider,
                clockProvider.getIfAvailable(Clock::systemDefaultZone)
        );
    }

    /**
     * 注册消息模板治理核心服务。
     *
     * @param extMessageTemplateMapper 模板表 Mapper
     * @param extMessageChannelMapper  渠道表 Mapper
     * @param renderEngine             防注入模板渲染引擎
     * @param tenantPropertiesProvider 多租户配置提供器
     * @return {@link MessageTemplateService}
     */
    @Bean
    @ConditionalOnMissingBean
    public MessageTemplateService messageTemplateService(
            ExtMessageTemplateMapper extMessageTemplateMapper,
            ExtMessageChannelMapper extMessageChannelMapper,
            MessageTemplateRenderEngine renderEngine,
            ObjectProvider<SolidTenantProperties> tenantPropertiesProvider
    ) {
        return new MessageTemplateService(
                extMessageTemplateMapper,
                extMessageChannelMapper,
                renderEngine,
                tenantPropertiesProvider
        );
    }

    /**
     * 可选短信底座桥接装配配置（仅当类路径存在 {@code ateng-boot-sms} 时激活）。
     */
    @Configuration(proxyBeanMethods = false)
    @ConditionalOnClass(name = "io.github.atengk.boot.sms.template.SmsTemplate")
    @ConditionalOnProperty(prefix = "ateng.solid.ext.message", name = "enabled", havingValue = "true")
    static class SmsAdapterConfiguration {

        @Bean
        @ConditionalOnMissingBean(SmsChannelClient.class)
        public SmsChannelClient smsChannelFoundationAdapter(
                ObjectProvider<io.github.atengk.boot.sms.template.SmsTemplate> smsTemplateProvider,
                ApplicationEventPublisher eventPublisher
        ) {
            return new SmsChannelFoundationAdapter(smsTemplateProvider, eventPublisher);
        }
    }

    /**
     * 可选邮件底座桥接装配配置（仅当类路径存在 {@code ateng-boot-mail} 时激活）。
     */
    @Configuration(proxyBeanMethods = false)
    @ConditionalOnClass(name = "io.github.atengk.boot.mail.template.MailTemplate")
    @ConditionalOnProperty(prefix = "ateng.solid.ext.message", name = "enabled", havingValue = "true")
    static class MailAdapterConfiguration {

        @Bean
        @ConditionalOnMissingBean(MailChannelClient.class)
        public MailChannelClient mailChannelFoundationAdapter(
                ObjectProvider<io.github.atengk.boot.mail.template.MailTemplate> mailTemplateProvider,
                ApplicationEventPublisher eventPublisher
        ) {
            return new MailChannelFoundationAdapter(mailTemplateProvider, eventPublisher);
        }
    }
}
