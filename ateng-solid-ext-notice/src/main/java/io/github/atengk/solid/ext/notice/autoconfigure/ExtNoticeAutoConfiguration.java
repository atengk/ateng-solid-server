package io.github.atengk.solid.ext.notice.autoconfigure;

import io.github.atengk.boot.flyway.spi.FlywayModuleRegistration;
import io.github.atengk.solid.common.properties.SolidTenantProperties;
import io.github.atengk.solid.common.spi.extension.ExtensionFlywayConventions;
import io.github.atengk.solid.common.spi.extension.SolidExtensionDescriptor;
import io.github.atengk.solid.ext.notice.controller.ExtNoticeController;
import io.github.atengk.solid.ext.notice.job.ExtNoticeScheduleJob;
import io.github.atengk.solid.ext.notice.mapper.ExtNoticeMapper;
import io.github.atengk.solid.ext.notice.mapper.ExtNoticeReceiptMapper;
import io.github.atengk.solid.ext.notice.properties.SolidExtNoticeProperties;
import io.github.atengk.solid.ext.notice.service.ExtNoticeManageService;
import io.github.atengk.solid.ext.notice.spi.NoticeChannelSender;
import io.github.atengk.solid.ext.notice.support.ExtNoticeReceiptBatchWriter;
import io.github.atengk.solid.system.api.service.RemoteRecipientService;
import org.mybatis.spring.annotation.MapperScan;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.boot.autoconfigure.AutoConfiguration;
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
import org.springframework.scheduling.config.ScheduledTaskRegistrar;
import org.springframework.scheduling.concurrent.ThreadPoolTaskExecutor;

/**
 * 通知公告与站内信扩展模块自动装配（双层可选开关与独立 Flyway 迁移，默认 {@code enabled=false} 零加载）。
 *
 * @author Ateng
 * @since 2026-12-05
 */
@AutoConfiguration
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
     * 仅在 {@code ateng.solid.ext.notice.enabled=true} 时装配扩展能力与定时扫描任务。
     */
    @Configuration(proxyBeanMethods = false)
    @EnableScheduling
    @ConditionalOnProperty(prefix = "ateng.solid.ext.notice", name = "enabled", havingValue = "true")
    @MapperScan("io.github.atengk.solid.ext.notice.mapper")
    @Import(ExtNoticeController.class)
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
    }
}
