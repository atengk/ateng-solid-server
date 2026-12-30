package io.github.atengk.solid.ext.notice.autoconfigure;

import io.github.atengk.boot.flyway.spi.FlywayModuleRegistration;
import io.github.atengk.boot.realtime.properties.RealtimeProperties;
import io.github.atengk.boot.realtime.sse.AtengSseController;
import io.github.atengk.boot.realtime.template.RealtimeTemplate;
import io.github.atengk.solid.common.properties.SolidTenantProperties;
import io.github.atengk.solid.common.spi.extension.ExtensionFlywayConventions;
import io.github.atengk.solid.common.spi.extension.SolidExtensionDescriptor;
import io.github.atengk.solid.ext.notice.controller.ExtNoticeController;
import io.github.atengk.solid.ext.notice.controller.ExtNoticeInboxController;
import io.github.atengk.solid.ext.notice.interceptor.ExtNoticeSseGuardInterceptor;
import io.github.atengk.solid.ext.notice.job.ExtNoticeScheduleJob;
import io.github.atengk.solid.ext.notice.listener.ExtNoticeUserDeletedListener;
import io.github.atengk.solid.ext.notice.mapper.ExtNoticeMapper;
import io.github.atengk.solid.ext.notice.mapper.ExtNoticeReceiptMapper;
import io.github.atengk.solid.ext.notice.mapper.ExtNoticeUserPrefMapper;
import io.github.atengk.solid.ext.notice.properties.SolidExtNoticeProperties;
import io.github.atengk.solid.ext.notice.search.ExtNoticeGlobalSearchProvider;
import io.github.atengk.solid.ext.notice.service.ExtNoticeInboxService;
import io.github.atengk.solid.ext.notice.service.ExtNoticeManageService;
import io.github.atengk.solid.ext.notice.service.ExtNoticePreferenceService;
import io.github.atengk.solid.ext.notice.spi.NoticeChannelSender;
import io.github.atengk.solid.ext.notice.spi.SseNoticeChannelSender;
import io.github.atengk.solid.ext.notice.support.ExtNoticePersonalAccessSupport;
import io.github.atengk.solid.ext.notice.support.ExtNoticeReceiptBatchWriter;
import io.github.atengk.solid.system.api.service.RemoteExtensionService;
import io.github.atengk.solid.system.api.service.RemoteRecipientService;
import io.github.atengk.solid.system.api.service.RemoteUserService;
import org.mybatis.spring.annotation.MapperScan;
import org.springframework.beans.factory.ListableBeanFactory;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.AutoConfigureAfter;
import org.springframework.boot.autoconfigure.AutoConfigureBefore;
import org.springframework.boot.autoconfigure.condition.ConditionalOnBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnClass;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Import;
import org.springframework.core.task.TaskExecutor;
import org.springframework.scheduling.annotation.EnableScheduling;
import org.springframework.scheduling.annotation.SchedulingConfigurer;
import org.springframework.scheduling.concurrent.ThreadPoolTaskExecutor;
import org.springframework.scheduling.config.ScheduledTaskRegistrar;
import org.springframework.util.StringUtils;
import org.springframework.web.servlet.config.annotation.InterceptorRegistry;
import org.springframework.web.servlet.config.annotation.WebMvcConfigurer;

import java.util.LinkedHashSet;
import java.util.Set;

/**
 * 通知公告与站内信扩展模块自动装配（双层可选开关、独立 Flyway 迁移与可选 SSE 实时通道）。
 *
 * @author Ateng
 * @since 2026-12-05
 */
@AutoConfiguration
@AutoConfigureAfter(name = "io.github.atengk.boot.realtime.autoconfigure.AtengRealtimeAutoConfiguration")
@AutoConfigureBefore(name = "io.github.atengk.solid.common.autoconfigure.NoticeCommonAutoConfiguration")
@EnableConfigurationProperties(SolidExtNoticeProperties.class)
public class ExtNoticeAutoConfiguration {

    /**
     * 扩展唯一标识
     */
    public static final String EXTENSION_ID = "notice";

    /**
     * 通知扩展独立 Flyway 模块执行顺序
     */
    public static final int NOTICE_FLYWAY_ORDER = ExtensionFlywayConventions.DEFAULT_MODULE_ORDER + 10;

    /**
     * 默认独占 SSE 流路径
     */
    public static final String DEFAULT_SSE_STREAM_PATH = "/admin/ext/notice/stream";

    private static final int SSE_GUARD_INTERCEPTOR_ORDER = 15;

    /**
     * 注册个人侧与 SSE 守卫共用的登录人归属租户访问裁决支持。
     *
     * @param tenantPropertiesProvider       多租户全局配置提供器
     * @param remoteExtensionServiceProvider 扩展套餐授权裁决契约提供器
     * @return 个人侧访问裁决支持
     */
    @Bean
    @ConditionalOnMissingBean
    public ExtNoticePersonalAccessSupport extNoticePersonalAccessSupport(
            ObjectProvider<SolidTenantProperties> tenantPropertiesProvider,
            ObjectProvider<RemoteExtensionService> remoteExtensionServiceProvider
    ) {
        return new ExtNoticePersonalAccessSupport(tenantPropertiesProvider, remoteExtensionServiceProvider);
    }

    /**
     * 当 {@code AtengSseController} 已装配到容器时（无论 {@code ext.notice.enabled} 是否误配），
     * 始终挂载前置 SSE 守卫拦截器以防止身份参数伪造、未授权租户接入或只开子开关裸露端点。
     */
    @Configuration(proxyBeanMethods = false)
    @ConditionalOnClass(AtengSseController.class)
    static class SseGuardWebMvcConfiguration implements WebMvcConfigurer {

        private final ListableBeanFactory beanFactory;
        private final SolidExtNoticeProperties noticeProperties;
        private final ExtNoticePersonalAccessSupport personalAccessSupport;
        private final ObjectProvider<RealtimeProperties> realtimePropertiesProvider;

        SseGuardWebMvcConfiguration(
                ListableBeanFactory beanFactory,
                SolidExtNoticeProperties noticeProperties,
                ExtNoticePersonalAccessSupport personalAccessSupport,
                ObjectProvider<RealtimeProperties> realtimePropertiesProvider
        ) {
            this.beanFactory = beanFactory;
            this.noticeProperties = noticeProperties;
            this.personalAccessSupport = personalAccessSupport;
            this.realtimePropertiesProvider = realtimePropertiesProvider;
        }

        @Override
        public void addInterceptors(InterceptorRegistry registry) {
            // 避免主启动类 @ComponentScan 提前解析 @ConditionalOnBean(AtengSseController.class) 漏挂守卫拦截器
            if (beanFactory.getBeanNamesForType(AtengSseController.class, false, false).length == 0) {
                return;
            }
            Set<String> patterns = new LinkedHashSet<>();
            patterns.add(DEFAULT_SSE_STREAM_PATH);
            RealtimeProperties realtimeProps = realtimePropertiesProvider.getIfAvailable();
            if (realtimeProps != null && realtimeProps.getSse() != null
                    && StringUtils.hasText(realtimeProps.getSse().getPath())) {
                patterns.add(realtimeProps.getSse().getPath().trim());
            }
            registry.addInterceptor(new ExtNoticeSseGuardInterceptor(noticeProperties, personalAccessSupport))
                    .addPathPatterns(patterns.toArray(String[]::new))
                    .order(SSE_GUARD_INTERCEPTOR_ORDER);
        }
    }

    /**
     * 仅在 {@code ateng.solid.ext.notice.enabled=true} 时装配扩展能力、个人收件箱与定时扫描任务。
     */
    @Configuration(proxyBeanMethods = false)
    @EnableScheduling
    @ConditionalOnProperty(prefix = "ateng.solid.ext.notice", name = "enabled", havingValue = "true")
    @MapperScan("io.github.atengk.solid.ext.notice.mapper")
    @Import({ExtNoticeController.class, ExtNoticeInboxController.class})
    static class EnabledNoticeConfiguration implements SchedulingConfigurer {

        private final ObjectProvider<ExtNoticeScheduleJob> scheduleJobProvider;
        private final SolidExtNoticeProperties noticeProperties;

        EnabledNoticeConfiguration(
                ObjectProvider<ExtNoticeScheduleJob> scheduleJobProvider,
                SolidExtNoticeProperties noticeProperties
        ) {
            this.scheduleJobProvider = scheduleJobProvider;
            this.noticeProperties = noticeProperties;
        }

        @Override
        public void configureTasks(ScheduledTaskRegistrar taskRegistrar) {
            ExtNoticeScheduleJob scheduleJob = scheduleJobProvider.getIfAvailable();
            if (scheduleJob != null) {
                taskRegistrar.addFixedDelayTask(
                        scheduleJob::scanAndTriggerDueNotices,
                        noticeProperties.getSchedulePollInterval()
                );
            }
        }

        /**
         * 注册通知扩展唯一能力描述符。
         *
         * @return {@link SolidExtensionDescriptor}
         */
        @Bean
        public SolidExtensionDescriptor extNoticeDescriptor() {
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
         * 注册通知扩展独立 Flyway 迁移模块（自动隔离独立历史表与租户拦截豁免）。
         *
         * @return {@link FlywayModuleRegistration}
         */
        @Bean
        @ConditionalOnClass(FlywayModuleRegistration.class)
        public FlywayModuleRegistration extNoticeFlywayRegistration() {
            return FlywayModuleRegistration.builder(ExtensionFlywayConventions.moduleName(EXTENSION_ID))
                    .locations(ExtensionFlywayConventions.migrationLocation(EXTENSION_ID))
                    .table(ExtensionFlywayConventions.historyTableName(EXTENSION_ID))
                    .baselineOnMigrate(true)
                    .baselineVersion(ExtensionFlywayConventions.DEFAULT_BASELINE_VERSION)
                    .order(NOTICE_FLYWAY_ORDER)
                    .build();
        }

        /**
         * 注册定向回执异步预写与通道触达专用受管线程池。
         *
         * @return 受管线程池执行器
         */
        @Bean(name = "extNoticeAsyncExecutor")
        @ConditionalOnMissingBean(name = "extNoticeAsyncExecutor")
        public ThreadPoolTaskExecutor extNoticeAsyncExecutor() {
            ThreadPoolTaskExecutor executor = new ThreadPoolTaskExecutor();
            executor.setCorePoolSize(2);
            executor.setMaxPoolSize(4);
            executor.setQueueCapacity(256);
            executor.setThreadNamePrefix("ext-notice-receipt-");
            executor.setWaitForTasksToCompleteOnShutdown(true);
            executor.setAwaitTerminationSeconds(15);
            executor.initialize();
            return executor;
        }

        /**
         * 注册跨库零方言分批幂等回执写入器。
         *
         * @param extNoticeReceiptMapper 回执持久层
         * @return 回执批写器
         */
        @Bean
        @ConditionalOnMissingBean
        public ExtNoticeReceiptBatchWriter extNoticeReceiptBatchWriter(
                ExtNoticeReceiptMapper extNoticeReceiptMapper
        ) {
            return new ExtNoticeReceiptBatchWriter(extNoticeReceiptMapper);
        }

        /**
         * 注册通知管理全生命周期与内部发信核心服务。
         *
         * @param extNoticeMapper              通知主表持久层
         * @param extNoticeReceiptMapper       通知回执持久层
         * @param receiptBatchWriter           回执批写器
         * @param noticeProperties             扩展强类型配置
         * @param tenantPropertiesProvider     多租户全局配置提供器
         * @param remoteRecipientService       只读收件人与组织查询契约
         * @param noticeChannelSendersProvider 通道派发 SPI 提供器
         * @param extNoticeAsyncExecutor       专用异步执行器
         * @return 通知管理与发信服务
         */
        @Bean
        @ConditionalOnMissingBean
        public ExtNoticeManageService extNoticeManageService(
                ExtNoticeMapper extNoticeMapper,
                ExtNoticeReceiptMapper extNoticeReceiptMapper,
                ExtNoticeReceiptBatchWriter receiptBatchWriter,
                SolidExtNoticeProperties noticeProperties,
                ObjectProvider<SolidTenantProperties> tenantPropertiesProvider,
                RemoteRecipientService remoteRecipientService,
                ObjectProvider<NoticeChannelSender> noticeChannelSendersProvider,
                @Qualifier("extNoticeAsyncExecutor") TaskExecutor extNoticeAsyncExecutor
        ) {
            return new ExtNoticeManageService(
                    extNoticeMapper,
                    extNoticeReceiptMapper,
                    receiptBatchWriter,
                    noticeProperties,
                    tenantPropertiesProvider,
                    remoteRecipientService,
                    noticeChannelSendersProvider,
                    extNoticeAsyncExecutor
            );
        }

        /**
         * 注册终端用户个人收件箱与未读聚合服务。
         *
         * @param extNoticeMapper        通知主表持久层
         * @param extNoticeReceiptMapper 通知回执持久层
         * @param receiptBatchWriter     回执批写器
         * @param personalAccessSupport  归属租户访问裁决支持
         * @param remoteUserService      用户基础档案远程契约
         * @param noticeProperties       扩展强类型配置
         * @return 个人收件箱服务
         */
        @Bean
        @ConditionalOnMissingBean
        public ExtNoticeInboxService extNoticeInboxService(
                ExtNoticeMapper extNoticeMapper,
                ExtNoticeReceiptMapper extNoticeReceiptMapper,
                ExtNoticeReceiptBatchWriter receiptBatchWriter,
                ExtNoticePersonalAccessSupport personalAccessSupport,
                RemoteUserService remoteUserService,
                SolidExtNoticeProperties noticeProperties
        ) {
            return new ExtNoticeInboxService(
                    extNoticeMapper,
                    extNoticeReceiptMapper,
                    receiptBatchWriter,
                    personalAccessSupport,
                    remoteUserService,
                    noticeProperties
            );
        }

        /**
         * 注册定时发布跨租户扫描调度任务。
         *
         * @param extNoticeMapper        通知主表持久层
         * @param extNoticeManageService 通知管理服务
         * @return 定时调度组件
         */
        @Bean
        @ConditionalOnMissingBean
        public ExtNoticeScheduleJob extNoticeScheduleJob(
                ExtNoticeMapper extNoticeMapper,
                ExtNoticeManageService extNoticeManageService
        ) {
            return new ExtNoticeScheduleJob(extNoticeMapper, extNoticeManageService);
        }

        /**
         * 注册跨端通知免打扰偏好管理服务。
         *
         * @param userPrefMapper        免打扰偏好持久层
         * @param personalAccessSupport 归属租户访问裁决支持
         * @return 跨端免打扰偏好服务
         */
        @Bean
        @ConditionalOnMissingBean
        public ExtNoticePreferenceService extNoticePreferenceService(
                ExtNoticeUserPrefMapper userPrefMapper,
                ExtNoticePersonalAccessSupport personalAccessSupport
        ) {
            return new ExtNoticePreferenceService(userPrefMapper, personalAccessSupport);
        }

        /**
         * 注册员工逻辑删除联动清理跨端通知免打扰偏好监听器。
         *
         * @param preferenceService 跨端免打扰偏好服务
         * @return 用户删除监听器
         */
        @Bean
        @ConditionalOnMissingBean
        public ExtNoticeUserDeletedListener extNoticeUserDeletedListener(
                ExtNoticePreferenceService preferenceService
        ) {
            return new ExtNoticeUserDeletedListener(preferenceService);
        }

        /**
         * 注册通知中心跨扩展全局聚合检索提供者（类别 {@code NOTICE}）。
         *
         * @param extNoticeMapper       通知主表持久层
         * @param personalAccessSupport 归属租户访问裁决支持
         * @param remoteUserService     用户基础档案远程契约
         * @return 全局检索提供者
         */
        @Bean
        @ConditionalOnMissingBean
        public ExtNoticeGlobalSearchProvider extNoticeGlobalSearchProvider(
                ExtNoticeMapper extNoticeMapper,
                ExtNoticePersonalAccessSupport personalAccessSupport,
                RemoteUserService remoteUserService
        ) {
            return new ExtNoticeGlobalSearchProvider(extNoticeMapper, personalAccessSupport, remoteUserService);
        }

    }

    /**
     * 仅在主开关、SSE 实时子开关同时启用，且共享实时底座已装配 SSE 控制器时挂载 SSE 通道实现。
     */
    @Configuration(proxyBeanMethods = false)
    @EnableConfigurationProperties(SolidExtNoticeProperties.class)
    @ConditionalOnClass({RealtimeTemplate.class, AtengSseController.class})
    @ConditionalOnProperty(
            prefix = "ateng.solid.ext.notice",
            name = {"enabled", "realtime-enabled"},
            havingValue = "true"
    )
    public static class SseChannelConfiguration {

        /**
         * 注册事务后 SSE 通知轻量信封通道实现。
         *
         * @param realtimeTemplate 实时通信模板
         * @param noticeProperties 通知扩展强类型配置
         * @return {@link SseNoticeChannelSender}
         */
        @Bean
        @ConditionalOnMissingBean(SseNoticeChannelSender.class)
        @ConditionalOnProperty(
                prefix = "ateng.boot.realtime",
                name = {"enabled", "sse.enabled"},
                havingValue = "true",
                matchIfMissing = true
        )
        @ConditionalOnBean({RealtimeTemplate.class, AtengSseController.class})
        public SseNoticeChannelSender sseNoticeChannelSender(
                RealtimeTemplate realtimeTemplate,
                SolidExtNoticeProperties noticeProperties
        ) {
            return new SseNoticeChannelSender(realtimeTemplate, noticeProperties);
        }
    }
}
