package io.github.atengk.solid.ext.taskcenter.autoconfigure;

import com.fasterxml.jackson.databind.ObjectMapper;
import io.github.atengk.boot.flyway.spi.FlywayModuleRegistration;
import io.github.atengk.boot.mybatisplus.properties.MybatisPlusProperties;
import io.github.atengk.boot.storage.properties.StorageProperties;
import io.github.atengk.boot.storage.template.StorageOperations;
import io.github.atengk.solid.common.event.DomainEventPublisher;
import io.github.atengk.solid.common.properties.SolidTenantProperties;
import io.github.atengk.solid.common.spi.extension.ExtensionFlywayConventions;
import io.github.atengk.solid.common.spi.extension.SolidExtensionDescriptor;
import io.github.atengk.solid.common.spi.notice.NoticeSendService;
import io.github.atengk.solid.common.spi.task.SolidAsyncTaskHandler;
import io.github.atengk.solid.ext.taskcenter.controller.ManageTaskController;
import io.github.atengk.solid.ext.taskcenter.controller.MyTaskController;
import io.github.atengk.solid.ext.taskcenter.controller.MyTaskUploadController;
import io.github.atengk.solid.ext.taskcenter.controller.TaskWebOperatorResolver;
import io.github.atengk.solid.ext.taskcenter.engine.AsyncTaskExecutionEngine;
import io.github.atengk.solid.ext.taskcenter.engine.LocalTaskCancelBus;
import io.github.atengk.solid.ext.taskcenter.engine.LocalTaskDistributedLock;
import io.github.atengk.solid.ext.taskcenter.engine.LocalTaskProgressStore;
import io.github.atengk.solid.ext.taskcenter.engine.RedisTaskCancelBus;
import io.github.atengk.solid.ext.taskcenter.engine.RedisTaskDistributedLock;
import io.github.atengk.solid.ext.taskcenter.engine.RedisTaskProgressStore;
import io.github.atengk.solid.ext.taskcenter.engine.TaskCancelBus;
import io.github.atengk.solid.ext.taskcenter.engine.TaskCancelCoordinator;
import io.github.atengk.solid.ext.taskcenter.engine.TaskConcurrencyLock;
import io.github.atengk.solid.ext.taskcenter.engine.TaskDistributedLock;
import io.github.atengk.solid.ext.taskcenter.engine.TaskHandlerRegistry;
import io.github.atengk.solid.ext.taskcenter.engine.TaskProgressStore;
import io.github.atengk.solid.ext.taskcenter.guard.ExtTaskCenterProdFailFastGuard;
import io.github.atengk.solid.ext.taskcenter.listener.TaskNoticeBridgeListener;
import io.github.atengk.solid.ext.taskcenter.listener.TaskUserDeletedListener;
import io.github.atengk.solid.ext.taskcenter.mapper.ExtAsyncTaskMapper;
import io.github.atengk.solid.ext.taskcenter.properties.SolidExtTaskCenterProperties;
import io.github.atengk.solid.ext.taskcenter.scheduler.TaskCleanupScheduler;
import io.github.atengk.solid.ext.taskcenter.scheduler.TaskOrphanRecoveryScheduler;
import io.github.atengk.solid.ext.taskcenter.service.DefaultSolidAsyncTaskSubmitter;
import io.github.atengk.solid.ext.taskcenter.service.ManageTaskService;
import io.github.atengk.solid.ext.taskcenter.service.MyTaskService;
import io.github.atengk.solid.ext.taskcenter.service.TaskUploadService;
import io.github.atengk.solid.ext.taskcenter.service.TaskViewAssembler;
import io.github.atengk.solid.ext.taskcenter.session.DefaultTaskUploadSessionStore;
import io.github.atengk.solid.ext.taskcenter.session.RedisTaskUploadSessionStore;
import io.github.atengk.solid.ext.taskcenter.session.TaskUploadSessionStore;
import io.github.atengk.solid.ext.taskcenter.support.TaskUploadSecurityGuard;
import io.github.atengk.solid.system.api.service.RemotePermissionService;
import io.github.atengk.solid.system.api.service.RemoteTenantService;
import org.mybatis.spring.annotation.MapperScan;
import org.springframework.beans.factory.ListableBeanFactory;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnClass;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingClass;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Import;
import org.springframework.context.annotation.Primary;
import org.springframework.core.env.Environment;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.listener.RedisMessageListenerContainer;
import org.springframework.scheduling.annotation.EnableScheduling;
import org.springframework.scheduling.annotation.SchedulingConfigurer;
import org.springframework.scheduling.config.ScheduledTaskRegistrar;
import org.springframework.transaction.support.TransactionTemplate;

import java.time.Clock;

/**
 * {@code ext-task-center} 异步任务中心扩展自动装配入口。
 * <p>
 * 默认关闭时仅绑定配置属性而不装配任何控制器、持久层 Mapper、Flyway 迁移、定时器或真实提交门面
 * （公共核维持 {@code NoopSolidAsyncTaskSubmitter}）；启用后同源装配至 {@code bootstrap} 与
 * {@code cloud-system}，并按顺序 {@code 180} 注册独立 Flyway 迁移，绝不向 {@code TenantIgnoreTableProvider}
 * 注册受行级租户隔离的 {@code ext_async_task}。
 * </p>
 *
 * @author Ateng
 * @since 2026-12-15
 */
@AutoConfiguration(
        beforeName = "io.github.atengk.solid.common.autoconfigure.TaskCommonAutoConfiguration",
        afterName = {
                "com.baomidou.mybatisplus.autoconfigure.MybatisPlusAutoConfiguration",
                "org.springframework.boot.autoconfigure.data.redis.RedisAutoConfiguration",
                "io.github.atengk.boot.redis.autoconfigure.AtengRedisAutoConfiguration"
        }
)
@EnableConfigurationProperties(SolidExtTaskCenterProperties.class)
public class ExtTaskCenterAutoConfiguration {

    /**
     * 扩展唯一标识（与菜单前缀 {@code ext:task-center:*}、配置前缀一致）
     */
    public static final String EXTENSION_ID = "task-center";

    /**
     * 异步任务中心独立 Flyway 迁移顺位
     */
    public static final int TASK_CENTER_FLYWAY_ORDER = ExtensionFlywayConventions.DEFAULT_MODULE_ORDER + 80;

    /**
     * 扩展开启态全量运行时装配（开关关闭时零副作用）。
     */
    @Configuration(proxyBeanMethods = false)
    @ConditionalOnProperty(prefix = "ateng.solid.ext.task-center", name = "enabled", havingValue = "true")
    @MapperScan("io.github.atengk.solid.ext.taskcenter.mapper")
    @Import({
            TaskWebOperatorResolver.class,
            MyTaskUploadController.class,
            MyTaskController.class,
            ManageTaskController.class
    })
    static class EnabledTaskCenterConfiguration {

        /**
         * 注册异步任务中心同库双生态独立 Flyway 迁移模块（执行顺位 {@code 180}）。
         *
         * @return {@link FlywayModuleRegistration}
         */
        @Bean
        @ConditionalOnClass(FlywayModuleRegistration.class)
        public FlywayModuleRegistration extTaskCenterFlywayRegistration() {
            return FlywayModuleRegistration.builder(ExtensionFlywayConventions.moduleName(EXTENSION_ID))
                    .locations(ExtensionFlywayConventions.migrationLocation(EXTENSION_ID))
                    .table(ExtensionFlywayConventions.historyTableName(EXTENSION_ID))
                    .baselineOnMigrate(true)
                    .baselineVersion(ExtensionFlywayConventions.DEFAULT_BASELINE_VERSION)
                    .order(TASK_CENTER_FLYWAY_ORDER)
                    .build();
        }

        /**
         * 注册异步任务中心扩展能力描述符 Bean（受租户套餐门禁约束、不向登录前暴露、双形态前端可见）。
         *
         * @return {@link SolidExtensionDescriptor}
         */
        @Bean
        @ConditionalOnMissingBean(name = "extTaskCenterDescriptor")
        public SolidExtensionDescriptor extTaskCenterDescriptor() {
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
         * 注册异步任务处理器 SPI 注册表。
         *
         * @param handlersProvider 容器发现的处理器集合提供器
         * @return {@link TaskHandlerRegistry}
         */
        @Bean
        @ConditionalOnMissingBean
        public TaskHandlerRegistry taskHandlerRegistry(ObjectProvider<SolidAsyncTaskHandler> handlersProvider) {
            return new TaskHandlerRegistry(handlersProvider.orderedStream().toList());
        }

        /**
         * 注册异步任务上传安全守卫（物理隔离独立 {@code StorageGuard}）。
         *
         * @param properties 任务中心配置属性
         * @return {@link TaskUploadSecurityGuard}
         */
        @Bean
        @ConditionalOnMissingBean
        public TaskUploadSecurityGuard taskUploadSecurityGuard(SolidExtTaskCenterProperties properties) {
            return new TaskUploadSecurityGuard(properties);
        }

        /**
         * 当类路径存在 Redis 客户端时，在 Bean 实例化阶段（Phase 2）按 {@code ObjectProvider} 延迟解析
         * {@link StringRedisTemplate}，规避 {@code @ComponentScan} 提前解析 {@code @ConditionalOnBean} 导致的假阴性。
         */
        @Configuration(proxyBeanMethods = false)
        @ConditionalOnProperty(prefix = "ateng.solid.ext.task-center", name = "enabled", havingValue = "true")
        @ConditionalOnClass(name = "org.springframework.data.redis.core.StringRedisTemplate")
        static class RedisAwareInfrastructureConfiguration {

            /**
             * 注册主自适应上传会话存储门面（Redis 启用且就绪时优先装配分布式 Redis 委托，否则降级由门面 Fail-Closed 或回落内存）。
             *
             * @param environmentProvider   环境提供器
             * @param redisTemplateProvider StringRedisTemplate 提供器
             * @param objectMapperProvider  可选 JSON 序列化器提供器
             * @return {@link TaskUploadSessionStore}
             */
            @Bean
            @Primary
            @ConditionalOnMissingBean(TaskUploadSessionStore.class)
            public TaskUploadSessionStore defaultTaskUploadSessionStore(
                    ObjectProvider<Environment> environmentProvider,
                    ObjectProvider<StringRedisTemplate> redisTemplateProvider,
                    ObjectProvider<ObjectMapper> objectMapperProvider
            ) {
                StringRedisTemplate redisTemplate = resolveActiveRedisTemplate(environmentProvider, redisTemplateProvider);
                TaskUploadSessionStore redisDelegate = redisTemplate != null
                        ? new RedisTaskUploadSessionStore(redisTemplate, resolveObjectMapper(objectMapperProvider))
                        : null;
                return new DefaultTaskUploadSessionStore(environmentProvider, redisDelegate);
            }

            /**
             * 注册分布式互斥锁（优先 Redis Lua 锁，未启用 Redis 时回落单机锁）。
             *
             * @param environmentProvider   环境提供器
             * @param redisTemplateProvider StringRedisTemplate 提供器
             * @return {@link TaskDistributedLock}
             */
            @Bean
            @ConditionalOnMissingBean(TaskDistributedLock.class)
            public TaskDistributedLock taskDistributedLock(
                    ObjectProvider<Environment> environmentProvider,
                    ObjectProvider<StringRedisTemplate> redisTemplateProvider
            ) {
                StringRedisTemplate redisTemplate = resolveActiveRedisTemplate(environmentProvider, redisTemplateProvider);
                return redisTemplate != null
                        ? new RedisTaskDistributedLock(redisTemplate)
                        : new LocalTaskDistributedLock();
            }

            /**
             * 注册任务热进度缓存（优先 Redis 存储，未启用 Redis 时回落本地存储）。
             *
             * @param environmentProvider   环境提供器
             * @param redisTemplateProvider StringRedisTemplate 提供器
             * @param objectMapperProvider  可选 JSON 序列化器提供器
             * @return {@link TaskProgressStore}
             */
            @Bean
            @ConditionalOnMissingBean(TaskProgressStore.class)
            public TaskProgressStore taskProgressStore(
                    ObjectProvider<Environment> environmentProvider,
                    ObjectProvider<StringRedisTemplate> redisTemplateProvider,
                    ObjectProvider<ObjectMapper> objectMapperProvider
            ) {
                StringRedisTemplate redisTemplate = resolveActiveRedisTemplate(environmentProvider, redisTemplateProvider);
                return redisTemplate != null
                        ? new RedisTaskProgressStore(redisTemplate, resolveObjectMapper(objectMapperProvider))
                        : new LocalTaskProgressStore();
            }

            /**
             * 注册跨实例取消信号总线（优先 Redis Pub/Sub，未启用 Redis 时回落本地总线）。
             *
             * @param environmentProvider       环境提供器
             * @param redisTemplateProvider     StringRedisTemplate 提供器
             * @param listenerContainerProvider 可选消息监听容器提供器
             * @return {@link TaskCancelBus}
             */
            @Bean
            @ConditionalOnMissingBean(TaskCancelBus.class)
            public TaskCancelBus taskCancelBus(
                    ObjectProvider<Environment> environmentProvider,
                    ObjectProvider<StringRedisTemplate> redisTemplateProvider,
                    ObjectProvider<RedisMessageListenerContainer> listenerContainerProvider
            ) {
                StringRedisTemplate redisTemplate = resolveActiveRedisTemplate(environmentProvider, redisTemplateProvider);
                return redisTemplate != null
                        ? new RedisTaskCancelBus(redisTemplate, listenerContainerProvider)
                        : new LocalTaskCancelBus();
            }

            private static StringRedisTemplate resolveActiveRedisTemplate(
                    ObjectProvider<Environment> environmentProvider,
                    ObjectProvider<StringRedisTemplate> redisTemplateProvider
            ) {
                if (!isRedisEnabled(environmentProvider)) {
                    return null;
                }
                return redisTemplateProvider != null ? redisTemplateProvider.getIfAvailable() : null;
            }

            private static ObjectMapper resolveObjectMapper(ObjectProvider<ObjectMapper> objectMapperProvider) {
                return objectMapperProvider != null
                        ? objectMapperProvider.getIfAvailable(ObjectMapper::new)
                        : new ObjectMapper();
            }
        }

        /**
         * 类路径缺失 Redis 客户端时注册全套单机/内存兜底实现。
         */
        @Configuration(proxyBeanMethods = false)
        @ConditionalOnProperty(prefix = "ateng.solid.ext.task-center", name = "enabled", havingValue = "true")
        @ConditionalOnMissingClass("org.springframework.data.redis.core.StringRedisTemplate")
        static class LocalFallbackInfrastructureConfiguration {

            /**
             * 注册无 Redis 依赖环境下的自适应上传会话存储门面。
             *
             * @param environmentProvider 环境提供器
             * @return {@link DefaultTaskUploadSessionStore}
             */
            @Bean
            @Primary
            @ConditionalOnMissingBean(TaskUploadSessionStore.class)
            public TaskUploadSessionStore defaultTaskUploadSessionStore(ObjectProvider<Environment> environmentProvider) {
                return new DefaultTaskUploadSessionStore(environmentProvider, null);
            }

            /**
             * 注册本地分布式锁兜底实现（仅当未装配 Redis 时启用）。
             *
             * @return {@link LocalTaskDistributedLock}
             */
            @Bean
            @ConditionalOnMissingBean(TaskDistributedLock.class)
            public TaskDistributedLock localTaskDistributedLock() {
                return new LocalTaskDistributedLock();
            }

            /**
             * 注册本地热进度缓存兜底实现（仅当未装配 Redis 时启用）。
             *
             * @return {@link LocalTaskProgressStore}
             */
            @Bean
            @ConditionalOnMissingBean(TaskProgressStore.class)
            public TaskProgressStore localTaskProgressStore() {
                return new LocalTaskProgressStore();
            }

            /**
             * 注册本地取消信号总线兜底实现（仅当未装配 Redis 时启用）。
             *
             * @return {@link LocalTaskCancelBus}
             */
            @Bean
            @ConditionalOnMissingBean(TaskCancelBus.class)
            public TaskCancelBus localTaskCancelBus() {
                return new LocalTaskCancelBus();
            }
        }

        private static boolean isRedisEnabled(ObjectProvider<Environment> environmentProvider) {
            Environment env = environmentProvider != null ? environmentProvider.getIfAvailable() : null;
            return env == null || !Boolean.FALSE.equals(env.getProperty("ateng.boot.redis.enabled", Boolean.class, Boolean.TRUE));
        }

        /**
         * 注册租户并发提交配额协同锁。
         *
         * @param distributedLock 分布式锁实现
         * @return {@link TaskConcurrencyLock}
         */
        @Bean
        @ConditionalOnMissingBean
        public TaskConcurrencyLock taskConcurrencyLock(TaskDistributedLock distributedLock) {
            return new TaskConcurrencyLock(distributedLock);
        }

        /**
         * 注册本机与跨实例联动取消协同器。
         *
         * @param cancelBus 取消信号总线
         * @return {@link TaskCancelCoordinator}
         */
        @Bean
        @ConditionalOnMissingBean
        public TaskCancelCoordinator taskCancelCoordinator(TaskCancelBus cancelBus) {
            return new TaskCancelCoordinator(cancelBus);
        }

        /**
         * 注册异步任务核心受管执行引擎。
         *
         * @param taskMapper                      任务 Mapper
         * @param handlerRegistry                 处理器注册表
         * @param properties                      任务中心配置
         * @param tenantPropertiesProvider        多租户开关配置提供器
         * @param remoteTenantServiceProvider     租户可用性契约提供器
         * @param remotePermissionServiceProvider 零密文权限复核契约提供器
         * @param storageOperationsProvider       对象存储门面提供器
         * @param domainEventPublisherProvider    领域事件发布器提供器
         * @param progressStore                   热进度存储
         * @param cancelCoordinator               取消协同器
         * @param objectMapperProvider            JSON 序列化器提供器
         * @param clockProvider                   可选时钟提供器
         * @return {@link AsyncTaskExecutionEngine}
         */
        @Bean
        @ConditionalOnMissingBean
        public AsyncTaskExecutionEngine asyncTaskExecutionEngine(
                ExtAsyncTaskMapper taskMapper,
                TaskHandlerRegistry handlerRegistry,
                SolidExtTaskCenterProperties properties,
                ObjectProvider<SolidTenantProperties> tenantPropertiesProvider,
                ObjectProvider<RemoteTenantService> remoteTenantServiceProvider,
                ObjectProvider<RemotePermissionService> remotePermissionServiceProvider,
                ObjectProvider<StorageOperations> storageOperationsProvider,
                ObjectProvider<DomainEventPublisher> domainEventPublisherProvider,
                TaskProgressStore progressStore,
                TaskCancelCoordinator cancelCoordinator,
                ObjectProvider<ObjectMapper> objectMapperProvider,
                ObjectProvider<Clock> clockProvider
        ) {
            return new AsyncTaskExecutionEngine(
                    taskMapper,
                    handlerRegistry,
                    properties,
                    tenantPropertiesProvider,
                    remoteTenantServiceProvider,
                    remotePermissionServiceProvider,
                    storageOperationsProvider,
                    domainEventPublisherProvider,
                    progressStore,
                    cancelCoordinator,
                    objectMapperProvider.getIfAvailable(ObjectMapper::new),
                    clockProvider.getIfAvailable(Clock::systemDefaultZone)
            );
        }

        /**
         * 注册脱敏任务视图组装器。
         *
         * @param handlerRegistry      处理器注册表
         * @param objectMapperProvider JSON 序列化器提供器
         * @param clockProvider        可选时钟提供器
         * @return {@link TaskViewAssembler}
         */
        @Bean
        @ConditionalOnMissingBean
        public TaskViewAssembler taskViewAssembler(
                TaskHandlerRegistry handlerRegistry,
                ObjectProvider<ObjectMapper> objectMapperProvider,
                ObjectProvider<Clock> clockProvider
        ) {
            return new TaskViewAssembler(
                    handlerRegistry,
                    objectMapperProvider.getIfAvailable(ObjectMapper::new),
                    clockProvider.getIfAvailable(Clock::systemDefaultZone)
            );
        }

        /**
         * 注册三模上传与提交一步消费安全闸服务。
         *
         * @param properties                      任务中心配置
         * @param handlerRegistry                 处理器注册表
         * @param securityGuard                   上传安全守卫
         * @param sessionStore                    上传会话存储（注入主路由门面）
         * @param storageOperationsProvider       对象存储门面提供器
         * @param storagePropertiesProvider       对象存储配置提供器
         * @param remotePermissionServiceProvider 权限复核契约提供器
         * @param clockProvider                   可选时钟提供器
         * @return {@link TaskUploadService}
         */
        @Bean
        @ConditionalOnMissingBean
        public TaskUploadService taskUploadService(
                SolidExtTaskCenterProperties properties,
                TaskHandlerRegistry handlerRegistry,
                TaskUploadSecurityGuard securityGuard,
                TaskUploadSessionStore sessionStore,
                ObjectProvider<StorageOperations> storageOperationsProvider,
                ObjectProvider<StorageProperties> storagePropertiesProvider,
                ObjectProvider<RemotePermissionService> remotePermissionServiceProvider,
                ObjectProvider<Clock> clockProvider
        ) {
            return new TaskUploadService(
                    properties,
                    handlerRegistry,
                    securityGuard,
                    sessionStore,
                    storageOperationsProvider,
                    storagePropertiesProvider,
                    remotePermissionServiceProvider,
                    clockProvider.getIfAvailable(Clock::systemDefaultZone)
            );
        }

        /**
         * 注册真实异步任务编程式提交门面（覆盖公共核 {@code NoopSolidAsyncTaskSubmitter}）。
         *
         * @param taskMapper          任务 Mapper
         * @param handlerRegistry     处理器注册表
         * @param properties          任务中心配置
         * @param concurrencyLock     租户并发提交锁
         * @param transactionTemplate 事务模板
         * @param executionEngine     受管执行引擎
         * @param clockProvider       可选时钟提供器
         * @return {@link DefaultSolidAsyncTaskSubmitter}
         */
        @Bean
        @ConditionalOnMissingBean
        public DefaultSolidAsyncTaskSubmitter defaultSolidAsyncTaskSubmitter(
                ExtAsyncTaskMapper taskMapper,
                TaskHandlerRegistry handlerRegistry,
                SolidExtTaskCenterProperties properties,
                TaskConcurrencyLock concurrencyLock,
                TransactionTemplate transactionTemplate,
                AsyncTaskExecutionEngine executionEngine,
                ObjectProvider<Clock> clockProvider
        ) {
            return new DefaultSolidAsyncTaskSubmitter(
                    taskMapper,
                    handlerRegistry,
                    properties,
                    concurrencyLock,
                    transactionTemplate,
                    executionEngine,
                    clockProvider.getIfAvailable(Clock::systemDefaultZone)
            );
        }

        /**
         * 注册个人自服务任务业务服务。
         *
         * @param taskMapper                      任务 Mapper
         * @param handlerRegistry                 处理器注册表
         * @param properties                      任务中心配置
         * @param taskUploadService               上传安全闸服务
         * @param taskSubmitter                   真实提交门面
         * @param progressStore                   热进度缓存
         * @param cancelCoordinator               取消协同器
         * @param executionEngine                 受管执行引擎
         * @param viewAssembler                   脱敏视图组装器
         * @param remotePermissionServiceProvider 权限校验契约提供器
         * @param storageOperationsProvider       对象存储门面提供器
         * @param objectMapperProvider            JSON 序列化器提供器
         * @param clockProvider                   可选时钟提供器
         * @return {@link MyTaskService}
         */
        @Bean
        @ConditionalOnMissingBean
        public MyTaskService myTaskService(
                ExtAsyncTaskMapper taskMapper,
                TaskHandlerRegistry handlerRegistry,
                SolidExtTaskCenterProperties properties,
                TaskUploadService taskUploadService,
                DefaultSolidAsyncTaskSubmitter taskSubmitter,
                TaskProgressStore progressStore,
                TaskCancelCoordinator cancelCoordinator,
                AsyncTaskExecutionEngine executionEngine,
                TaskViewAssembler viewAssembler,
                ObjectProvider<RemotePermissionService> remotePermissionServiceProvider,
                ObjectProvider<StorageOperations> storageOperationsProvider,
                ObjectProvider<ObjectMapper> objectMapperProvider,
                ObjectProvider<Clock> clockProvider
        ) {
            return new MyTaskService(
                    taskMapper,
                    handlerRegistry,
                    properties,
                    taskUploadService,
                    taskSubmitter,
                    progressStore,
                    cancelCoordinator,
                    executionEngine,
                    viewAssembler,
                    remotePermissionServiceProvider,
                    storageOperationsProvider,
                    objectMapperProvider.getIfAvailable(ObjectMapper::new),
                    clockProvider.getIfAvailable(Clock::systemDefaultZone)
            );
        }

        /**
         * 注册全租户异步任务治理业务服务。
         *
         * @param taskMapper        任务 Mapper
         * @param progressStore     热进度缓存
         * @param cancelCoordinator 取消协同器
         * @param executionEngine   受管执行引擎
         * @param viewAssembler     脱敏视图组装器
         * @param clockProvider     可选时钟提供器
         * @return {@link ManageTaskService}
         */
        @Bean
        @ConditionalOnMissingBean
        public ManageTaskService manageTaskService(
                ExtAsyncTaskMapper taskMapper,
                TaskProgressStore progressStore,
                TaskCancelCoordinator cancelCoordinator,
                AsyncTaskExecutionEngine executionEngine,
                TaskViewAssembler viewAssembler,
                ObjectProvider<Clock> clockProvider
        ) {
            return new ManageTaskService(
                    taskMapper,
                    progressStore,
                    cancelCoordinator,
                    executionEngine,
                    viewAssembler,
                    clockProvider.getIfAvailable(Clock::systemDefaultZone)
            );
        }

        /**
         * 注册用户逻辑删除联动取消未决异步任务事件监听器。
         *
         * @param taskMapper        任务 Mapper
         * @param cancelCoordinator 取消协同器
         * @param progressStore     热进度缓存
         * @param executionEngine   受管执行引擎
         * @param clockProvider     可选时钟提供器
         * @return {@link TaskUserDeletedListener}
         */
        @Bean
        @ConditionalOnMissingBean
        public TaskUserDeletedListener taskUserDeletedListener(
                ExtAsyncTaskMapper taskMapper,
                TaskCancelCoordinator cancelCoordinator,
                TaskProgressStore progressStore,
                AsyncTaskExecutionEngine executionEngine,
                ObjectProvider<Clock> clockProvider
        ) {
            return new TaskUserDeletedListener(
                    taskMapper,
                    cancelCoordinator,
                    progressStore,
                    executionEngine,
                    clockProvider.getIfAvailable(Clock::systemDefaultZone)
            );
        }

        /**
         * 注册异步任务非取消终态向站内信中心桥接投递的事件监听器（零跨扩展强依赖）。
         *
         * @param properties                任务中心配置
         * @param noticeSendServiceProvider 站内通知投递 SPI 提供器
         * @return {@link TaskNoticeBridgeListener}
         */
        @Bean
        @ConditionalOnMissingBean
        public TaskNoticeBridgeListener taskNoticeBridgeListener(
                SolidExtTaskCenterProperties properties,
                ObjectProvider<NoticeSendService> noticeSendServiceProvider
        ) {
            return new TaskNoticeBridgeListener(properties, noticeSendServiceProvider);
        }

        /**
         * 注册两类孤儿任务（租约失联 + 排队滞留）分布式单点自愈调度器。
         *
         * @param taskMapper      任务 Mapper
         * @param properties      任务中心配置
         * @param distributedLock 分布式锁
         * @param progressStore   热进度缓存
         * @param executionEngine 受管执行引擎
         * @param clockProvider   可选时钟提供器
         * @return {@link TaskOrphanRecoveryScheduler}
         */
        @Bean
        @ConditionalOnMissingBean
        public TaskOrphanRecoveryScheduler taskOrphanRecoveryScheduler(
                ExtAsyncTaskMapper taskMapper,
                SolidExtTaskCenterProperties properties,
                TaskDistributedLock distributedLock,
                TaskProgressStore progressStore,
                AsyncTaskExecutionEngine executionEngine,
                ObjectProvider<Clock> clockProvider
        ) {
            return new TaskOrphanRecoveryScheduler(
                    taskMapper,
                    properties,
                    distributedLock,
                    progressStore,
                    executionEngine,
                    clockProvider.getIfAvailable(Clock::systemDefaultZone)
            );
        }

        /**
         * 注册每日低峰三级清理与 B67 对象存储前缀兜底清扫调度器。
         *
         * @param taskMapper                任务 Mapper
         * @param properties                任务中心配置
         * @param distributedLock           分布式锁
         * @param storageOperationsProvider 对象存储门面提供器
         * @param clockProvider             可选时钟提供器
         * @return {@link TaskCleanupScheduler}
         */
        @Bean
        @ConditionalOnMissingBean
        public TaskCleanupScheduler taskCleanupScheduler(
                ExtAsyncTaskMapper taskMapper,
                SolidExtTaskCenterProperties properties,
                TaskDistributedLock distributedLock,
                ObjectProvider<StorageOperations> storageOperationsProvider,
                ObjectProvider<Clock> clockProvider
        ) {
            return new TaskCleanupScheduler(
                    taskMapper,
                    properties,
                    distributedLock,
                    storageOperationsProvider,
                    clockProvider.getIfAvailable(Clock::systemDefaultZone)
            );
        }

        /**
         * 注册生产环境启动期 Redis 与加密主密钥 Fail-Fast 防呆守卫。
         *
         * @param properties                    任务中心配置
         * @param environment                   Spring 环境
         * @param beanFactory                   容器 Bean 工厂
         * @param mybatisPlusPropertiesProvider MyBatis-Plus 加密属性提供器
         * @return {@link ExtTaskCenterProdFailFastGuard}
         */
        @Bean
        @ConditionalOnMissingBean
        public ExtTaskCenterProdFailFastGuard extTaskCenterProdFailFastGuard(
                SolidExtTaskCenterProperties properties,
                Environment environment,
                ListableBeanFactory beanFactory,
                ObjectProvider<MybatisPlusProperties> mybatisPlusPropertiesProvider
        ) {
            return new ExtTaskCenterProdFailFastGuard(
                    properties,
                    environment,
                    beanFactory,
                    mybatisPlusPropertiesProvider
            );
        }
    }

    /**
     * 仅在任务中心扩展开启时激活 Spring 定时调度，驱动孤儿自愈巡检与夜间三级清理。
     */
    @Configuration(proxyBeanMethods = false)
    @EnableScheduling
    @ConditionalOnProperty(prefix = "ateng.solid.ext.task-center", name = "enabled", havingValue = "true")
    static class TaskCenterSchedulingConfiguration implements SchedulingConfigurer {

        private final ObjectProvider<TaskOrphanRecoveryScheduler> orphanRecoverySchedulerProvider;
        private final SolidExtTaskCenterProperties taskCenterProperties;

        TaskCenterSchedulingConfiguration(
                ObjectProvider<TaskOrphanRecoveryScheduler> orphanRecoverySchedulerProvider,
                SolidExtTaskCenterProperties taskCenterProperties
        ) {
            this.orphanRecoverySchedulerProvider = orphanRecoverySchedulerProvider;
            this.taskCenterProperties = taskCenterProperties;
        }

        @Override
        public void configureTasks(ScheduledTaskRegistrar taskRegistrar) {
            TaskOrphanRecoveryScheduler scheduler = orphanRecoverySchedulerProvider.getIfAvailable();
            if (scheduler != null) {
                taskRegistrar.addFixedDelayTask(
                        scheduler::scheduledRecoverOrphans,
                        taskCenterProperties.getOrphanScanInterval()
                );
            }
        }
    }
}
