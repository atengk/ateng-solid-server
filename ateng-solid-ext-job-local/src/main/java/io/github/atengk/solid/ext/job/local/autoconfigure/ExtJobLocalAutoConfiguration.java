package io.github.atengk.solid.ext.job.local.autoconfigure;

import com.fasterxml.jackson.databind.ObjectMapper;
import io.github.atengk.boot.core.context.ContextCopyingTaskDecorator;
import io.github.atengk.boot.core.spi.TenantIgnoreTableProvider;
import io.github.atengk.boot.flyway.spi.FlywayModuleRegistration;
import io.github.atengk.boot.job.local.lock.JobClusterLockProvider;
import io.github.atengk.boot.job.local.properties.JobLocalProperties;
import io.github.atengk.boot.job.local.storage.JobLogStorageProvider;
import io.github.atengk.boot.job.local.storage.JobMetadataRepository;
import io.github.atengk.boot.job.local.sync.LocalJobClusterSyncProvider;
import io.github.atengk.boot.job.local.sync.LocalJobDynamicReloadHandler;
import io.github.atengk.boot.job.local.template.LocalJobTemplate;
import io.github.atengk.boot.job.local.tenant.TenantProvider;
import io.github.atengk.solid.common.properties.SolidTenantProperties;
import io.github.atengk.solid.common.spi.extension.ExtensionFlywayConventions;
import io.github.atengk.solid.common.spi.extension.SolidExtensionDescriptor;
import io.github.atengk.solid.ext.job.local.controller.ExtJobLocalController;
import io.github.atengk.solid.ext.job.local.handler.ExtJobLocalLogCleanupJob;
import io.github.atengk.solid.ext.job.local.handler.SolidDemoEchoJobHandler;
import io.github.atengk.solid.ext.job.local.mapper.ExtJobLogMapper;
import io.github.atengk.solid.ext.job.local.mapper.ExtJobMapper;
import io.github.atengk.solid.ext.job.local.properties.SolidExtJobLocalProperties;
import io.github.atengk.solid.ext.job.local.service.ExtJobLocalLogService;
import io.github.atengk.solid.ext.job.local.service.ExtJobLocalManageService;
import io.github.atengk.solid.ext.job.local.spi.SolidLocalJobHandler;
import io.github.atengk.solid.ext.job.local.spi.SolidLocalJobHandlerRegistry;
import io.github.atengk.solid.ext.job.local.storage.DbJobLogStorageProvider;
import io.github.atengk.solid.ext.job.local.storage.DbJobMetadataRepository;
import io.github.atengk.solid.ext.job.local.storage.ExtJobLogCleanupService;
import io.github.atengk.solid.ext.job.local.support.DynamicJobBootstrapLifecycle;
import io.github.atengk.solid.ext.job.local.support.ExtJobLocalDynamicReloadHandler;
import io.github.atengk.solid.ext.job.local.support.ExtJobLocalParamSupport;
import io.github.atengk.solid.ext.job.local.support.ExtJobLocalPlatformAccessSupport;
import io.github.atengk.solid.ext.job.local.support.SolidTenantProvider;
import io.github.atengk.solid.system.api.service.RemoteTenantService;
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
import org.springframework.core.env.Environment;
import org.springframework.core.task.AsyncTaskExecutor;
import org.springframework.scheduling.concurrent.ThreadPoolTaskExecutor;

import java.util.Set;
import java.util.concurrent.ThreadPoolExecutor;

/**
 * 平台级轻量定时任务管理扩展自动装配，负责单开关零装配隔离、独立 Flyway 迁移、
 * 多租户忽略表注册及先于底座的数据库仓储/微批日志/租户提供者 SPI 覆盖。
 *
 * @author Ateng
 * @since 2026-12-08
 */
@AutoConfiguration(
        afterName = "com.baomidou.mybatisplus.autoconfigure.MybatisPlusAutoConfiguration",
        beforeName = "io.github.atengk.boot.job.local.config.AtengJobLocalAutoConfiguration"
)
@EnableConfigurationProperties(SolidExtJobLocalProperties.class)
public class ExtJobLocalAutoConfiguration {

    /**
     * 扩展唯一标识
     */
    public static final String EXTENSION_ID = "job-local";

    /**
     * 定时任务扩展独立 Flyway 模块执行顺序
     */
    public static final int JOB_LOCAL_FLYWAY_ORDER = ExtensionFlywayConventions.DEFAULT_MODULE_ORDER + 20;

    /**
     * 仅当 {@code ateng.solid.ext.job-local.enabled=true} 时装配管理端接口、数据库持久层、调度扩展与生命周期组件。
     */
    @Configuration(proxyBeanMethods = false)
    @ConditionalOnProperty(prefix = "ateng.solid.ext.job-local", name = "enabled", havingValue = "true")
    @MapperScan("io.github.atengk.solid.ext.job.local.mapper")
    @Import(ExtJobLocalController.class)
    static class EnabledJobLocalConfiguration {

        /**
         * 注册定时任务扩展唯一能力描述符（平台专属，不进普通租户套餐）。
         *
         * @return {@link SolidExtensionDescriptor}
         */
        @Bean
        public SolidExtensionDescriptor extJobLocalDescriptor() {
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
                    return false;
                }
            };
        }

        /**
         * 注册定时任务扩展独立 Flyway 迁移模块（自动隔离历史表与租户拦截豁免）。
         *
         * @return {@link FlywayModuleRegistration}
         */
        @Bean
        @ConditionalOnClass(FlywayModuleRegistration.class)
        public FlywayModuleRegistration extJobLocalFlywayRegistration() {
            return FlywayModuleRegistration.builder(ExtensionFlywayConventions.moduleName(EXTENSION_ID))
                    .locations(ExtensionFlywayConventions.migrationLocation(EXTENSION_ID))
                    .table(ExtensionFlywayConventions.historyTableName(EXTENSION_ID))
                    .baselineOnMigrate(true)
                    .baselineVersion(ExtensionFlywayConventions.DEFAULT_BASELINE_VERSION)
                    .order(JOB_LOCAL_FLYWAY_ORDER)
                    .build();
        }

        /**
         * 向持久化底座多租户过滤器贡献平台无租户全局表忽略白名单（{@code ext_job} 与 {@code ext_job_log}）。
         *
         * @return {@link TenantIgnoreTableProvider}
         */
        @Bean
        public TenantIgnoreTableProvider extJobLocalTenantIgnoreTableProvider() {
            return () -> Set.of("ext_job", "ext_job_log");
        }

        /**
         * 注册平台默认租户真实归属隔离守卫。
         *
         * @param tenantPropertiesProvider 多租户全局配置提供器
         * @return 平台访问守卫支持
         */
        @Bean
        @ConditionalOnMissingBean
        public ExtJobLocalPlatformAccessSupport extJobLocalPlatformAccessSupport(
                ObjectProvider<SolidTenantProperties> tenantPropertiesProvider
        ) {
            return new ExtJobLocalPlatformAccessSupport(tenantPropertiesProvider);
        }

        /**
         * 注册任务参数 JSON 校验、保留键剥离与浅合并辅助组件。
         *
         * @param objectMapperProvider Jackson 序列化器提供器
         * @return 参数处理支持组件
         */
        @Bean
        @ConditionalOnMissingBean
        public ExtJobLocalParamSupport extJobLocalParamSupport(ObjectProvider<ObjectMapper> objectMapperProvider) {
            return new ExtJobLocalParamSupport(objectMapperProvider.getIfAvailable(ObjectMapper::new));
        }

        /**
         * 按开关注册无副作用内置演示白名单处理器 {@code solidDemoEchoHandler}。
         *
         * @param environment Spring 环境对象
         * @return 演示处理器 Bean
         */
        @Bean
        @ConditionalOnProperty(prefix = "ateng.solid.ext.job-local", name = "demo-handler-enabled", havingValue = "true")
        @ConditionalOnMissingBean(SolidDemoEchoJobHandler.class)
        public SolidDemoEchoJobHandler solidDemoEchoJobHandler(Environment environment) {
            return new SolidDemoEchoJobHandler(environment);
        }

        /**
         * 注册启动期白名单处理器只读索引表。
         *
         * @param handlerProvider 白名单处理器集合提供器
         * @return 只读处理器注册表
         */
        @Bean
        @ConditionalOnMissingBean
        public SolidLocalJobHandlerRegistry solidLocalJobHandlerRegistry(
                ObjectProvider<SolidLocalJobHandler> handlerProvider
        ) {
            return new SolidLocalJobHandlerRegistry(handlerProvider);
        }

        /**
         * 注册 ANSI 两步零方言历史日志分批清理服务。
         *
         * @param extJobLogMapper 日志持久层
         * @param properties      扩展强类型配置
         * @return 日志清理服务
         */
        @Bean
        @ConditionalOnMissingBean
        public ExtJobLogCleanupService extJobLogCleanupService(
                ExtJobLogMapper extJobLogMapper,
                SolidExtJobLocalProperties properties
        ) {
            return new ExtJobLogCleanupService(extJobLogMapper, properties);
        }

        /**
         * 注册内置夜间低峰定期分批清理历史执行日志静态任务。
         *
         * @param cleanupService 日志分批清理服务
         * @param properties     扩展强类型配置
         * @return 定时清理任务 Bean
         */
        @Bean
        @ConditionalOnMissingBean
        public ExtJobLocalLogCleanupJob extJobLocalLogCleanupJob(
                ExtJobLogCleanupService cleanupService,
                SolidExtJobLocalProperties properties
        ) {
            return new ExtJobLocalLogCleanupJob(cleanupService, properties);
        }

        /**
         * 覆盖注册数据库持久化任务元数据仓储（先于底座装配，保证静态与动态元数据持久落库与保列更新）。
         *
         * @param extJobMapper 台账持久层
         * @return {@link JobMetadataRepository}
         */
        @Bean
        @ConditionalOnMissingBean(JobMetadataRepository.class)
        public JobMetadataRepository dbJobMetadataRepository(ExtJobMapper extJobMapper) {
            return new DbJobMetadataRepository(extJobMapper);
        }

        /**
         * 覆盖注册有界异步微批日志存储与集群单调快照组件（同时作为受管 {@code SmartLifecycle} 编排启停相序）。
         *
         * @param extJobLogMapper 日志持久层
         * @param extJobMapper    台账持久层
         * @param cleanupService  日志分批清理服务
         * @param properties      扩展强类型配置
         * @return {@link DbJobLogStorageProvider}
         */
        @Bean
        @ConditionalOnMissingBean(JobLogStorageProvider.class)
        public DbJobLogStorageProvider dbJobLogStorageProvider(
                ExtJobLogMapper extJobLogMapper,
                ExtJobMapper extJobMapper,
                ExtJobLogCleanupService cleanupService,
                SolidExtJobLocalProperties properties
        ) {
            return new DbJobLogStorageProvider(extJobLogMapper, extJobMapper, cleanupService, properties);
        }

        /**
         * 覆盖注册底座多租户发现 SPI（单租户直返 {@code ["0"]}，多租户委托 {@link RemoteTenantService}）。
         *
         * @param tenantPropertiesProvider    多租户全局配置提供器
         * @param remoteTenantServiceProvider 可用租户契约提供器
         * @return {@link TenantProvider}
         */
        @Bean
        @ConditionalOnMissingBean(TenantProvider.class)
        public TenantProvider solidTenantProvider(
                ObjectProvider<SolidTenantProperties> tenantPropertiesProvider,
                ObjectProvider<RemoteTenantService> remoteTenantServiceProvider
        ) {
            return new SolidTenantProvider(tenantPropertiesProvider, remoteTenantServiceProvider);
        }

        /**
         * 注册动态任务按需重建与跨副本 {@code RELOAD} 同步处理器。
         *
         * @param extJobMapper    台账持久层
         * @param handlerRegistry 白名单处理器注册表
         * @param paramSupport    参数校验与浅合并支持
         * @return {@link LocalJobDynamicReloadHandler}
         */
        @Bean
        @ConditionalOnMissingBean(LocalJobDynamicReloadHandler.class)
        public ExtJobLocalDynamicReloadHandler extJobLocalDynamicReloadHandler(
                ExtJobMapper extJobMapper,
                SolidLocalJobHandlerRegistry handlerRegistry,
                ExtJobLocalParamSupport paramSupport
        ) {
            return new ExtJobLocalDynamicReloadHandler(extJobMapper, handlerRegistry, paramSupport);
        }

        /**
         * 注册动态任务启动装载生命周期组件（先于底座调度启动激活，缺失处理器容错跳过不删库）。
         *
         * @param extJobMapper     台账持久层
         * @param reloadHandler    动态重建处理器
         * @param localJobTemplate 底座任务门面
         * @return 动态任务启动装载组件
         */
        @Bean
        @ConditionalOnMissingBean
        public DynamicJobBootstrapLifecycle dynamicJobBootstrapLifecycle(
                ExtJobMapper extJobMapper,
                ExtJobLocalDynamicReloadHandler reloadHandler,
                LocalJobTemplate localJobTemplate
        ) {
            return new DynamicJobBootstrapLifecycle(extJobMapper, reloadHandler, localJobTemplate);
        }

        /**
         * 注册手动异步触发专用有界受管线程池（满队立即拒绝并转换为业务错误码 114009）。
         *
         * @param properties 扩展强类型配置
         * @return 有界异步执行器
         */
        @Bean(name = "extJobLocalTriggerExecutor")
        @ConditionalOnMissingBean(name = "extJobLocalTriggerExecutor")
        public ThreadPoolTaskExecutor extJobLocalTriggerExecutor(SolidExtJobLocalProperties properties) {
            ThreadPoolTaskExecutor executor = new ThreadPoolTaskExecutor();
            executor.setCorePoolSize(properties.getTriggerPoolCoreSize());
            executor.setMaxPoolSize(properties.getTriggerPoolMaxSize());
            executor.setQueueCapacity(properties.getTriggerQueueCapacity());
            executor.setThreadNamePrefix("ext-job-local-trigger-");
            executor.setTaskDecorator(new ContextCopyingTaskDecorator());
            executor.setRejectedExecutionHandler(new ThreadPoolExecutor.AbortPolicy());
            executor.setWaitForTasksToCompleteOnShutdown(true);
            executor.setAwaitTerminationSeconds(15);
            executor.initialize();
            return executor;
        }

        /**
         * 注册定时任务全生命周期管理与异步触发服务。
         *
         * @param extJobMapper                   台账持久层
         * @param localJobTemplate               底座统一任务操作门面
         * @param handlerRegistry                白名单处理器注册表
         * @param logStorageProvider             有界异步日志组件
         * @param platformAccessSupport          平台访问守卫
         * @param paramSupport                   参数校验与浅合并支持
         * @param properties                     扩展强类型配置
         * @param triggerExecutor                有界手动异步触发执行器
         * @param tenantPropertiesProvider       多租户配置提供器
         * @param remoteTenantServiceProvider    可用租户契约提供器
         * @param clusterLockProviderHolder      集群锁提供器
         * @param clusterSyncProviderHolder      集群同步提供器
         * @param bootJobLocalPropertiesProvider 底座配置提供器
         * @return 定时任务管理服务
         */
        @Bean
        @ConditionalOnMissingBean
        public ExtJobLocalManageService extJobLocalManageService(
                ExtJobMapper extJobMapper,
                LocalJobTemplate localJobTemplate,
                SolidLocalJobHandlerRegistry handlerRegistry,
                DbJobLogStorageProvider logStorageProvider,
                ExtJobLocalPlatformAccessSupport platformAccessSupport,
                ExtJobLocalParamSupport paramSupport,
                SolidExtJobLocalProperties properties,
                @Qualifier("extJobLocalTriggerExecutor") AsyncTaskExecutor triggerExecutor,
                ObjectProvider<SolidTenantProperties> tenantPropertiesProvider,
                ObjectProvider<RemoteTenantService> remoteTenantServiceProvider,
                ObjectProvider<JobClusterLockProvider> clusterLockProviderHolder,
                ObjectProvider<LocalJobClusterSyncProvider> clusterSyncProviderHolder,
                ObjectProvider<JobLocalProperties> bootJobLocalPropertiesProvider
        ) {
            return new ExtJobLocalManageService(
                    extJobMapper,
                    localJobTemplate,
                    handlerRegistry,
                    logStorageProvider,
                    platformAccessSupport,
                    paramSupport,
                    properties,
                    triggerExecutor,
                    tenantPropertiesProvider,
                    remoteTenantServiceProvider,
                    clusterLockProviderHolder,
                    clusterSyncProviderHolder,
                    bootJobLocalPropertiesProvider
            );
        }

        /**
         * 注册定时任务执行日志查询与手工清理服务。
         *
         * @param extJobLogMapper       日志持久层
         * @param cleanupService        ANSI 两步分批清理服务
         * @param platformAccessSupport 平台访问守卫
         * @return 任务日志管理服务
         */
        @Bean
        @ConditionalOnMissingBean
        public ExtJobLocalLogService extJobLocalLogService(
                ExtJobLogMapper extJobLogMapper,
                ExtJobLogCleanupService cleanupService,
                ExtJobLocalPlatformAccessSupport platformAccessSupport
        ) {
            return new ExtJobLocalLogService(extJobLogMapper, cleanupService, platformAccessSupport);
        }
    }
}
