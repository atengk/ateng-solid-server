package io.github.atengk.solid.ext.workflow.autoconfigure;

import com.fasterxml.jackson.databind.ObjectMapper;
import io.github.atengk.boot.flyway.spi.FlywayModuleRegistration;
import io.github.atengk.boot.storage.properties.StorageProperties;
import io.github.atengk.boot.storage.template.StorageOperations;
import io.github.atengk.boot.workflow.properties.WorkflowProperties;
import io.github.atengk.boot.workflow.spi.WorkflowAssigneeResolver;
import io.github.atengk.boot.workflow.spi.WorkflowOperatorProvider;
import io.github.atengk.boot.workflow.spi.WorkflowServiceTaskHandler;
import io.github.atengk.boot.workflow.spi.WorkflowTenantProvider;
import io.github.atengk.boot.workflow.spi.repository.CcRecordRepository;
import io.github.atengk.boot.workflow.spi.repository.ExecutionTokenRepository;
import io.github.atengk.boot.workflow.spi.repository.ProcessDefinitionRepository;
import io.github.atengk.boot.workflow.spi.repository.ProcessDefinitionVersionRepository;
import io.github.atengk.boot.workflow.spi.repository.ProcessInstanceRepository;
import io.github.atengk.boot.workflow.spi.repository.TaskHistoryRepository;
import io.github.atengk.boot.workflow.spi.repository.WorkflowTaskRepository;
import io.github.atengk.boot.workflow.template.WorkflowTemplate;
import io.github.atengk.solid.common.event.DomainEventPublisher;
import io.github.atengk.solid.common.properties.SolidTenantProperties;
import io.github.atengk.solid.common.spi.extension.ExtensionFlywayConventions;
import io.github.atengk.solid.common.spi.extension.SolidExtensionDescriptor;
import io.github.atengk.solid.common.spi.message.MessageSendService;
import io.github.atengk.solid.common.spi.notice.NoticeSendService;
import io.github.atengk.solid.ext.workflow.api.properties.SolidExtWorkflowProperties;
import io.github.atengk.solid.ext.workflow.api.service.RemoteWorkflowService;
import io.github.atengk.solid.ext.workflow.attachment.DefaultWorkflowAttachmentUploadSessionStore;
import io.github.atengk.solid.ext.workflow.attachment.RedisWorkflowAttachmentUploadSessionStore;
import io.github.atengk.solid.ext.workflow.attachment.WorkflowAttachmentSecurityGuard;
import io.github.atengk.solid.ext.workflow.attachment.WorkflowAttachmentService;
import io.github.atengk.solid.ext.workflow.attachment.WorkflowAttachmentUploadSessionStore;
import io.github.atengk.solid.ext.workflow.controller.WorkflowApprovalPhraseController;
import io.github.atengk.solid.ext.workflow.controller.WorkflowAttachmentController;
import io.github.atengk.solid.ext.workflow.controller.WorkflowDefinitionController;
import io.github.atengk.solid.ext.workflow.controller.WorkflowInstanceController;
import io.github.atengk.solid.ext.workflow.controller.WorkflowManageController;
import io.github.atengk.solid.ext.workflow.controller.WorkflowWebOperatorResolver;
import io.github.atengk.solid.ext.workflow.controller.WorkflowWorkbenchController;
import io.github.atengk.solid.ext.workflow.guard.ExtWorkflowProdFailFastGuard;
import io.github.atengk.solid.ext.workflow.handler.AmountRiskTagServiceTaskHandler;
import io.github.atengk.solid.ext.workflow.listener.WorkflowApprovalPhraseUserDeletedListener;
import io.github.atengk.solid.ext.workflow.listener.WorkflowNotificationListener;
import io.github.atengk.solid.ext.workflow.mapper.ExtWfApprovalPhraseMapper;
import io.github.atengk.solid.ext.workflow.mapper.ExtWfAttachmentMapper;
import io.github.atengk.solid.ext.workflow.preset.WorkflowPresetLibrary;
import io.github.atengk.solid.ext.workflow.resolver.SolidWorkflowAssigneeResolver;
import io.github.atengk.solid.ext.workflow.scheduler.LocalWorkflowDistributedLock;
import io.github.atengk.solid.ext.workflow.scheduler.RedisWorkflowDistributedLock;
import io.github.atengk.solid.ext.workflow.scheduler.WorkflowAttachmentCleanupScheduler;
import io.github.atengk.solid.ext.workflow.scheduler.WorkflowDistributedLock;
import io.github.atengk.solid.ext.workflow.search.ExtWorkflowGlobalSearchProvider;
import io.github.atengk.solid.ext.workflow.security.WorkflowFormReadMasker;
import io.github.atengk.solid.ext.workflow.security.WorkflowInstanceAccessGuard;
import io.github.atengk.solid.ext.workflow.service.DefaultRemoteWorkflowService;
import io.github.atengk.solid.ext.workflow.service.WorkflowApprovalPhraseService;
import io.github.atengk.solid.ext.workflow.service.WorkflowBatchApproveService;
import io.github.atengk.solid.ext.workflow.service.WorkflowDefinitionManageService;
import io.github.atengk.solid.ext.workflow.service.WorkflowMonitorManageService;
import io.github.atengk.solid.ext.workflow.service.WorkflowRuntimeService;
import io.github.atengk.solid.ext.workflow.service.WorkflowViewAssembler;
import io.github.atengk.solid.ext.workflow.spi.SolidWorkflowOperatorProvider;
import io.github.atengk.solid.ext.workflow.spi.SolidWorkflowTenantProvider;
import io.github.atengk.solid.ext.workflow.support.WorkflowNodePolicySupport;
import io.github.atengk.solid.ext.workflow.validator.WorkflowDefinitionValidator;
import io.github.atengk.solid.system.api.service.RemoteExtensionService;
import io.github.atengk.solid.system.api.service.RemoteRecipientService;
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
import org.springframework.scheduling.annotation.EnableScheduling;
import org.springframework.transaction.PlatformTransactionManager;

import java.time.Clock;

/**
 * {@code ext-workflow} 轻量审批工作流核心自动装配入口。
 * <p>
 * 默认关闭时仅绑定配置属性，零 Mapper、零单轨 Flyway 迁移、零定时器与零引擎 SPI 覆盖；
 * 开启后排在 {@code AtengWorkflowAutoConfiguration} 之前覆盖多租户/操作人 SPI 并装配全部安全核心，
 * 注册顺位 {@code 190} 的单轨双库 {@code ext_workflow} Flyway 迁移与受套餐门禁约束的扩展描述符。
 * </p>
 *
 * @author Ateng
 * @since 2026-12-15
 */
@AutoConfiguration(
        beforeName = "io.github.atengk.boot.workflow.autoconfigure.AtengWorkflowAutoConfiguration",
        afterName = {
                "com.baomidou.mybatisplus.autoconfigure.MybatisPlusAutoConfiguration",
                "io.github.atengk.boot.mybatisplus.autoconfigure.AtengMybatisPlusAutoConfiguration",
                "org.springframework.boot.autoconfigure.data.redis.RedisAutoConfiguration",
                "io.github.atengk.boot.redis.autoconfigure.AtengRedisAutoConfiguration"
        }
)
@EnableConfigurationProperties(SolidExtWorkflowProperties.class)
public class ExtWorkflowAutoConfiguration {

    /**
     * 扩展唯一标识
     */
    public static final String EXTENSION_ID = "workflow";

    /**
     * 单轨工作流数据库迁移执行顺位（190，排在 task-center 180 之后与 audit-diff 200 之前）
     */
    public static final int WORKFLOW_FLYWAY_ORDER = ExtensionFlywayConventions.DEFAULT_MODULE_ORDER + 90;

    /**
     * 工作流扩展启用态全量核心装配配置。
     */
    @Configuration(proxyBeanMethods = false)
    @ConditionalOnProperty(prefix = "ateng.solid.ext.workflow", name = "enabled", havingValue = "true")
    @MapperScan("io.github.atengk.solid.ext.workflow.mapper")
    @Import({
            WorkflowWebOperatorResolver.class,
            WorkflowDefinitionController.class,
            WorkflowInstanceController.class,
            WorkflowWorkbenchController.class,
            WorkflowApprovalPhraseController.class,
            WorkflowManageController.class,
            WorkflowAttachmentController.class
    })
    static class EnabledWorkflowConfiguration {

        /**
         * 注册单轨双库工作流 Flyway 迁移模块（顺位 {@code 190}，基线 {@code 0}）。
         *
         * @return {@link FlywayModuleRegistration}
         */
        @Bean
        @ConditionalOnClass(FlywayModuleRegistration.class)
        public FlywayModuleRegistration extWorkflowFlywayRegistration() {
            return FlywayModuleRegistration.builder(ExtensionFlywayConventions.moduleName(EXTENSION_ID))
                    .locations(ExtensionFlywayConventions.migrationLocation(EXTENSION_ID))
                    .table(ExtensionFlywayConventions.historyTableName(EXTENSION_ID))
                    .baselineOnMigrate(true)
                    .baselineVersion(ExtensionFlywayConventions.DEFAULT_BASELINE_VERSION)
                    .order(WORKFLOW_FLYWAY_ORDER)
                    .build();
        }

        /**
         * 注册审批工作流扩展能力描述符 Bean（受租户套餐菜单边界管控、不向登录前暴露、双轨前端可用）。
         *
         * @return {@link SolidExtensionDescriptor}
         */
        @Bean
        @ConditionalOnMissingBean(name = "extWorkflowDescriptor")
        public SolidExtensionDescriptor extWorkflowDescriptor() {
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
         * 注册覆盖底座默认值的多租户上下文提供者 SPI。
         *
         * @param tenantPropertiesProvider 全局多租户配置提供器
         * @return {@link WorkflowTenantProvider}
         */
        @Bean
        @ConditionalOnMissingBean(WorkflowTenantProvider.class)
        public WorkflowTenantProvider solidWorkflowTenantProvider(
                ObjectProvider<SolidTenantProperties> tenantPropertiesProvider
        ) {
            return new SolidWorkflowTenantProvider(tenantPropertiesProvider);
        }

        /**
         * 注册覆盖底座默认值的操作人上下文提供者 SPI。
         *
         * @return {@link WorkflowOperatorProvider}
         */
        @Bean
        @ConditionalOnMissingBean(WorkflowOperatorProvider.class)
        public WorkflowOperatorProvider solidWorkflowOperatorProvider() {
            return new SolidWorkflowOperatorProvider();
        }

        /**
         * 注册接管全部 7 类选人方式的安全选人解析器。
         *
         * @param remoteRecipientService 跨模块收件人与汇报线解析服务
         * @param properties             工作流扩展配置属性
         * @return {@link SolidWorkflowAssigneeResolver}
         */
        @Bean
        @ConditionalOnMissingBean
        public SolidWorkflowAssigneeResolver solidWorkflowAssigneeResolver(
                RemoteRecipientService remoteRecipientService,
                SolidExtWorkflowProperties properties
        ) {
            return new SolidWorkflowAssigneeResolver(remoteRecipientService, properties);
        }

        /**
         * 注册内置金额风控打标服务节点处理器（{@code workflow_amount_risk_tag}）。
         *
         * @return {@link AmountRiskTagServiceTaskHandler}
         */
        @Bean
        @ConditionalOnMissingBean(name = "amountRiskTagServiceTaskHandler")
        public AmountRiskTagServiceTaskHandler amountRiskTagServiceTaskHandler() {
            return new AmountRiskTagServiceTaskHandler();
        }

        /**
         * 注册节点动作策略与发起范围校验器。
         *
         * @param remoteRecipientService 跨模块收件人与组织展开服务
         * @return {@link WorkflowNodePolicySupport}
         */
        @Bean
        @ConditionalOnMissingBean
        public WorkflowNodePolicySupport workflowNodePolicySupport(RemoteRecipientService remoteRecipientService) {
            return new WorkflowNodePolicySupport(remoteRecipientService);
        }

        /**
         * 注册流程定义发布与干跑全量强校验器。
         *
         * @param extProperties              工作流扩展属性
         * @param workflowPropertiesProvider 底座引擎属性提供器
         * @param objectMapperProvider       JSON 序列化器提供器
         * @param handlersProvider           已注册服务节点处理器提供器
         * @return {@link WorkflowDefinitionValidator}
         */
        @Bean
        @ConditionalOnMissingBean
        public WorkflowDefinitionValidator workflowDefinitionValidator(
                SolidExtWorkflowProperties extProperties,
                ObjectProvider<WorkflowProperties> workflowPropertiesProvider,
                ObjectProvider<ObjectMapper> objectMapperProvider,
                ObjectProvider<WorkflowServiceTaskHandler> handlersProvider
        ) {
            return new WorkflowDefinitionValidator(
                    extProperties,
                    workflowPropertiesProvider.getIfAvailable(WorkflowProperties::new),
                    objectMapperProvider.getIfAvailable(ObjectMapper::new),
                    handlersProvider
            );
        }

        /**
         * 注册流程实例防越权（IDOR）守卫。
         *
         * @param taskRepository     任务仓储 SPI
         * @param ccRecordRepository 抄送记录仓储 SPI
         * @return {@link WorkflowInstanceAccessGuard}
         */
        @Bean
        @ConditionalOnMissingBean
        public WorkflowInstanceAccessGuard workflowInstanceAccessGuard(
                WorkflowTaskRepository taskRepository,
                CcRecordRepository ccRecordRepository
        ) {
            return new WorkflowInstanceAccessGuard(taskRepository, ccRecordRepository);
        }

        /**
         * 注册读侧四视角 HIDDEN 字段剥离仲裁器。
         *
         * @return {@link WorkflowFormReadMasker}
         */
        @Bean
        @ConditionalOnMissingBean
        public WorkflowFormReadMasker workflowFormReadMasker() {
            return new WorkflowFormReadMasker();
        }

        /**
         * 注册内置只读示范预设模板库。
         *
         * @return {@link WorkflowPresetLibrary}
         */
        @Bean
        @ConditionalOnMissingBean
        public WorkflowPresetLibrary workflowPresetLibrary() {
            return new WorkflowPresetLibrary();
        }

        /**
         * 注册审批附件独立安全守卫。
         *
         * @param properties 工作流扩展属性
         * @return {@link WorkflowAttachmentSecurityGuard}
         */
        @Bean
        @ConditionalOnMissingBean
        public WorkflowAttachmentSecurityGuard workflowAttachmentSecurityGuard(
                SolidExtWorkflowProperties properties
        ) {
            return new WorkflowAttachmentSecurityGuard(properties);
        }

        /**
         * 类路径存在 Redis 客户端时，在 Bean 实例化阶段按 {@code ObjectProvider} 延迟解析 {@link StringRedisTemplate}。
         */
        @Configuration(proxyBeanMethods = false)
        @ConditionalOnProperty(prefix = "ateng.solid.ext.workflow", name = "enabled", havingValue = "true")
        @ConditionalOnClass(name = "org.springframework.data.redis.core.StringRedisTemplate")
        static class RedisAwareInfrastructureConfiguration {

            /**
             * 注册主上传会话存储路由门面（Redis 启用且就绪时优先使用 Redis 原子委托）。
             *
             * @param environmentProvider   环境提供器
             * @param redisTemplateProvider StringRedisTemplate 提供器
             * @param objectMapperProvider  可选 JSON 序列化器提供器
             * @return {@link WorkflowAttachmentUploadSessionStore}
             */
            @Bean
            @Primary
            @ConditionalOnMissingBean(WorkflowAttachmentUploadSessionStore.class)
            public WorkflowAttachmentUploadSessionStore workflowAttachmentUploadSessionStore(
                    ObjectProvider<Environment> environmentProvider,
                    ObjectProvider<StringRedisTemplate> redisTemplateProvider,
                    ObjectProvider<ObjectMapper> objectMapperProvider
            ) {
                StringRedisTemplate redisTemplate = resolveActiveRedisTemplate(environmentProvider, redisTemplateProvider);
                ObjectMapper objectMapper = objectMapperProvider != null
                        ? objectMapperProvider.getIfAvailable(ObjectMapper::new)
                        : new ObjectMapper();
                WorkflowAttachmentUploadSessionStore redisDelegate = redisTemplate != null
                        ? new RedisWorkflowAttachmentUploadSessionStore(redisTemplate, objectMapper)
                        : null;
                return new DefaultWorkflowAttachmentUploadSessionStore(environmentProvider, redisDelegate);
            }

            /**
             * 注册分布式清理锁（Redis 就绪时使用 Redis 分布式锁，否则回落本地锁）。
             *
             * @param environmentProvider   环境提供器
             * @param redisTemplateProvider StringRedisTemplate 提供器
             * @return {@link WorkflowDistributedLock}
             */
            @Bean
            @ConditionalOnMissingBean(WorkflowDistributedLock.class)
            public WorkflowDistributedLock workflowDistributedLock(
                    ObjectProvider<Environment> environmentProvider,
                    ObjectProvider<StringRedisTemplate> redisTemplateProvider
            ) {
                StringRedisTemplate redisTemplate = resolveActiveRedisTemplate(environmentProvider, redisTemplateProvider);
                return redisTemplate != null
                        ? new RedisWorkflowDistributedLock(redisTemplate)
                        : new LocalWorkflowDistributedLock();
            }

            private static StringRedisTemplate resolveActiveRedisTemplate(
                    ObjectProvider<Environment> environmentProvider,
                    ObjectProvider<StringRedisTemplate> redisTemplateProvider
            ) {
                Environment env = environmentProvider != null ? environmentProvider.getIfAvailable() : null;
                boolean redisEnabled = env == null || !Boolean.FALSE.equals(
                        env.getProperty("ateng.boot.redis.enabled", Boolean.class, Boolean.TRUE)
                );
                if (!redisEnabled) {
                    return null;
                }
                return redisTemplateProvider != null ? redisTemplateProvider.getIfAvailable() : null;
            }
        }

        /**
         * 类路径缺失 Redis 客户端时注册审批附件上传会话与清理锁的单机/内存兜底实现。
         */
        @Configuration(proxyBeanMethods = false)
        @ConditionalOnProperty(prefix = "ateng.solid.ext.workflow", name = "enabled", havingValue = "true")
        @ConditionalOnMissingClass("org.springframework.data.redis.core.StringRedisTemplate")
        static class LocalFallbackInfrastructureConfiguration {

            /**
             * 注册无 Redis 类路径环境下的上传会话路由门面。
             *
             * @param environmentProvider 环境提供器
             * @return {@link WorkflowAttachmentUploadSessionStore}
             */
            @Bean
            @Primary
            @ConditionalOnMissingBean(WorkflowAttachmentUploadSessionStore.class)
            public WorkflowAttachmentUploadSessionStore workflowAttachmentUploadSessionStore(
                    ObjectProvider<Environment> environmentProvider
            ) {
                return new DefaultWorkflowAttachmentUploadSessionStore(environmentProvider, null);
            }

            /**
             * 注册单机/离线测试用分布式锁兜底实现。
             *
             * @return {@link WorkflowDistributedLock}
             */
            @Bean
            @ConditionalOnMissingBean(WorkflowDistributedLock.class)
            public WorkflowDistributedLock localWorkflowDistributedLock() {
                return new LocalWorkflowDistributedLock();
            }
        }

        /**
         * 注册审批附件受控上传、CAS 防嫁接绑定与防越权下载服务。
         *
         * @param properties                扩展配置属性
         * @param securityGuard             附件安全守卫
         * @param sessionStore              上传会话存储
         * @param attachmentMapper          附件台账 Mapper
         * @param instanceRepository        流程实例仓储
         * @param versionRepository         流程版本仓储
         * @param accessGuard               IDOR 访问守卫
         * @param formReadMasker            读侧字段剥离仲裁器
         * @param storageOperationsProvider 对象存储门面提供器
         * @param storagePropertiesProvider 存储驱动配置提供器
         * @param clockProvider             可选时钟提供器
         * @return {@link WorkflowAttachmentService}
         */
        @Bean
        @ConditionalOnMissingBean
        public WorkflowAttachmentService workflowAttachmentService(
                SolidExtWorkflowProperties properties,
                WorkflowAttachmentSecurityGuard securityGuard,
                WorkflowAttachmentUploadSessionStore sessionStore,
                ExtWfAttachmentMapper attachmentMapper,
                ProcessInstanceRepository instanceRepository,
                ProcessDefinitionVersionRepository versionRepository,
                WorkflowInstanceAccessGuard accessGuard,
                WorkflowFormReadMasker formReadMasker,
                ObjectProvider<StorageOperations> storageOperationsProvider,
                ObjectProvider<StorageProperties> storagePropertiesProvider,
                ObjectProvider<Clock> clockProvider
        ) {
            return new WorkflowAttachmentService(
                    properties,
                    securityGuard,
                    sessionStore,
                    attachmentMapper,
                    instanceRepository,
                    versionRepository,
                    accessGuard,
                    formReadMasker,
                    storageOperationsProvider,
                    storagePropertiesProvider,
                    clockProvider.getIfAvailable(Clock::systemDefaultZone)
            );
        }

        /**
         * 注册每日低峰草稿孤儿附件清理与临时前缀兜底清扫调度器。
         *
         * @param attachmentMapper          附件台账 Mapper
         * @param properties                扩展配置属性
         * @param distributedLock           分布式锁
         * @param storageOperationsProvider 对象存储门面提供器
         * @param clockProvider             可选时钟提供器
         * @return {@link WorkflowAttachmentCleanupScheduler}
         */
        @Bean
        @ConditionalOnMissingBean
        public WorkflowAttachmentCleanupScheduler workflowAttachmentCleanupScheduler(
                ExtWfAttachmentMapper attachmentMapper,
                SolidExtWorkflowProperties properties,
                WorkflowDistributedLock distributedLock,
                ObjectProvider<StorageOperations> storageOperationsProvider,
                ObjectProvider<Clock> clockProvider
        ) {
            return new WorkflowAttachmentCleanupScheduler(
                    attachmentMapper,
                    properties,
                    distributedLock,
                    storageOperationsProvider,
                    clockProvider.getIfAvailable(Clock::systemDefaultZone)
            );
        }

        /**
         * 注册跨模块远程审批工作流服务默认实现。
         *
         * @param workflowTemplate      工作流编程门面
         * @param versionRepository     发布版本仓储
         * @param instanceRepository    运行实例仓储
         * @param nodePolicySupport     节点动作与发起范围校验器
         * @param assigneeResolver      全量选人守卫
         * @param attachmentService     附件防嫁接服务
         * @param domainEventPublisher  领域事件发布器
         * @return {@link RemoteWorkflowService}
         */
        @Bean
        @ConditionalOnMissingBean(DefaultRemoteWorkflowService.class)
        public RemoteWorkflowService defaultRemoteWorkflowService(
                WorkflowTemplate workflowTemplate,
                ProcessDefinitionVersionRepository versionRepository,
                ProcessInstanceRepository instanceRepository,
                WorkflowNodePolicySupport nodePolicySupport,
                SolidWorkflowAssigneeResolver assigneeResolver,
                WorkflowAttachmentService attachmentService,
                DomainEventPublisher domainEventPublisher
        ) {
            return new DefaultRemoteWorkflowService(
                    workflowTemplate,
                    versionRepository,
                    instanceRepository,
                    nodePolicySupport,
                    assigneeResolver,
                    attachmentService,
                    domainEventPublisher
            );
        }

        /**
         * 注册工作流视图装配器与批量用户解析工具。
         *
         * @param recipientServiceProvider   组织选人服务提供器
         * @param workflowPropertiesProvider 底座引擎属性提供器
         * @return {@link WorkflowViewAssembler}
         */
        @Bean
        @ConditionalOnMissingBean
        public WorkflowViewAssembler workflowViewAssembler(
                ObjectProvider<RemoteRecipientService> recipientServiceProvider,
                ObjectProvider<WorkflowProperties> workflowPropertiesProvider
        ) {
            return new WorkflowViewAssembler(recipientServiceProvider, workflowPropertiesProvider);
        }

        /**
         * 注册流程定义治理、白名单发现、预设模板与选人聚合服务。
         *
         * @param workflowTemplate            工作流门面
         * @param definitionRepository        流程定义仓储
         * @param definitionValidator         流程定义强校验器
         * @param presetLibrary               只读示范预设库
         * @param serviceTaskHandlersProvider 自动节点处理器白名单提供器
         * @param recipientServiceProvider    组织选人服务提供器
         * @param viewAssembler               视图装配器
         * @return {@link WorkflowDefinitionManageService}
         */
        @Bean
        @ConditionalOnMissingBean
        public WorkflowDefinitionManageService workflowDefinitionManageService(
                WorkflowTemplate workflowTemplate,
                ProcessDefinitionRepository definitionRepository,
                WorkflowDefinitionValidator definitionValidator,
                WorkflowPresetLibrary presetLibrary,
                ObjectProvider<WorkflowServiceTaskHandler> serviceTaskHandlersProvider,
                ObjectProvider<RemoteRecipientService> recipientServiceProvider,
                WorkflowViewAssembler viewAssembler
        ) {
            return new WorkflowDefinitionManageService(
                    workflowTemplate,
                    definitionRepository,
                    definitionValidator,
                    presetLibrary,
                    serviceTaskHandlersProvider,
                    recipientServiceProvider,
                    viewAssembler
            );
        }

        /**
         * 注册工作流个人发起、审批办理与抄送工作台核心服务。
         *
         * @param workflowTemplate     工作流门面
         * @param definitionRepository 流程定义仓储
         * @param versionRepository    发布版本仓储
         * @param instanceRepository   实例仓储
         * @param tokenRepository      令牌仓储
         * @param taskRepository       任务仓储
         * @param historyRepository    流水仓储
         * @param nodePolicySupport    节点动作与发起范围策略校验器
         * @param assigneeResolver     全量选人守卫
         * @param accessGuard          参与身份 IDOR 守卫
         * @param formReadMasker       读侧隐藏字段剥离仲裁器
         * @param attachmentService    审批附件服务
         * @param domainEventPublisher 领域事件发布器
         * @param viewAssembler        视图装配器
         * @return {@link WorkflowRuntimeService}
         */
        @Bean
        @ConditionalOnMissingBean
        public WorkflowRuntimeService workflowRuntimeService(
                WorkflowTemplate workflowTemplate,
                ProcessDefinitionRepository definitionRepository,
                ProcessDefinitionVersionRepository versionRepository,
                ProcessInstanceRepository instanceRepository,
                ExecutionTokenRepository tokenRepository,
                WorkflowTaskRepository taskRepository,
                TaskHistoryRepository historyRepository,
                WorkflowNodePolicySupport nodePolicySupport,
                SolidWorkflowAssigneeResolver assigneeResolver,
                WorkflowInstanceAccessGuard accessGuard,
                WorkflowFormReadMasker formReadMasker,
                WorkflowAttachmentService attachmentService,
                DomainEventPublisher domainEventPublisher,
                WorkflowViewAssembler viewAssembler
        ) {
            return new WorkflowRuntimeService(
                    workflowTemplate,
                    definitionRepository,
                    versionRepository,
                    instanceRepository,
                    tokenRepository,
                    taskRepository,
                    historyRepository,
                    nodePolicySupport,
                    assigneeResolver,
                    accessGuard,
                    formReadMasker,
                    attachmentService,
                    domainEventPublisher,
                    viewAssembler
            );
        }

        /**
         * 注册全租户实例监控排查与管理员干预服务。
         *
         * @param workflowTemplate     工作流门面
         * @param definitionRepository 流程定义仓储
         * @param versionRepository    发布版本仓储
         * @param instanceRepository   实例仓储
         * @param tokenRepository      令牌仓储
         * @param taskRepository       任务仓储
         * @param historyRepository    流水仓储
         * @param assigneeResolver     全量选人守卫
         * @param formReadMasker       读侧字段仲裁器
         * @param domainEventPublisher 领域事件发布器
         * @param viewAssembler        视图装配器
         * @return {@link WorkflowMonitorManageService}
         */
        @Bean
        @ConditionalOnMissingBean
        public WorkflowMonitorManageService workflowMonitorManageService(
                WorkflowTemplate workflowTemplate,
                ProcessDefinitionRepository definitionRepository,
                ProcessDefinitionVersionRepository versionRepository,
                ProcessInstanceRepository instanceRepository,
                ExecutionTokenRepository tokenRepository,
                WorkflowTaskRepository taskRepository,
                TaskHistoryRepository historyRepository,
                SolidWorkflowAssigneeResolver assigneeResolver,
                WorkflowFormReadMasker formReadMasker,
                DomainEventPublisher domainEventPublisher,
                WorkflowViewAssembler viewAssembler
        ) {
            return new WorkflowMonitorManageService(
                    workflowTemplate,
                    definitionRepository,
                    versionRepository,
                    instanceRepository,
                    tokenRepository,
                    taskRepository,
                    historyRepository,
                    assigneeResolver,
                    formReadMasker,
                    domainEventPublisher,
                    viewAssembler
            );
        }

        /**
         * 注册工作流提交后通知联动与离职协同非破坏性监听器。
         *
         * @param properties                扩展配置属性
         * @param instanceRepository        实例仓储
         * @param noticeSendServiceProvider 站内信门面提供器
         * @param messageSendServiceProvider 外部消息门面提供器
         * @return {@link WorkflowNotificationListener}
         */
        @Bean
        @ConditionalOnMissingBean
        public WorkflowNotificationListener workflowNotificationListener(
                SolidExtWorkflowProperties properties,
                ProcessInstanceRepository instanceRepository,
                ObjectProvider<NoticeSendService> noticeSendServiceProvider,
                ObjectProvider<MessageSendService> messageSendServiceProvider
        ) {
            return new WorkflowNotificationListener(
                    properties,
                    instanceRepository,
                    noticeSendServiceProvider,
                    messageSendServiceProvider
            );
        }

        /**
         * 注册生产环境启动期 Fail-Fast 防呆守卫。
         *
         * @param extProperties              工作流扩展属性
         * @param environment                Spring 环境对象
         * @param beanFactory                容器 Bean 工厂
         * @param workflowPropertiesProvider 底座引擎属性提供器
         * @return {@link ExtWorkflowProdFailFastGuard}
         */
        @Bean
        @ConditionalOnMissingBean
        public ExtWorkflowProdFailFastGuard extWorkflowProdFailFastGuard(
                SolidExtWorkflowProperties extProperties,
                Environment environment,
                ListableBeanFactory beanFactory,
                ObjectProvider<WorkflowProperties> workflowPropertiesProvider
        ) {
            return new ExtWorkflowProdFailFastGuard(
                    extProperties,
                    environment,
                    beanFactory,
                    workflowPropertiesProvider
            );
        }

        /**
         * 注册逐条独立事务的审批待办快捷批量同意编排服务。
         *
         * @param runtimeService             工作流运行时服务
         * @param taskRepository             任务仓储
         * @param instanceRepository         实例仓储
         * @param versionRepository          定义版本仓储
         * @param formReadMasker             字段权限与必填预判仲裁器
         * @param transactionManagerProvider 事务管理器提供器
         * @return {@link WorkflowBatchApproveService}
         */
        @Bean
        @ConditionalOnMissingBean
        public WorkflowBatchApproveService workflowBatchApproveService(
                WorkflowRuntimeService runtimeService,
                WorkflowTaskRepository taskRepository,
                ProcessInstanceRepository instanceRepository,
                ProcessDefinitionVersionRepository versionRepository,
                WorkflowFormReadMasker formReadMasker,
                ObjectProvider<PlatformTransactionManager> transactionManagerProvider
        ) {
            return new WorkflowBatchApproveService(
                    runtimeService,
                    taskRepository,
                    instanceRepository,
                    versionRepository,
                    formReadMasker,
                    transactionManagerProvider
            );
        }

        /**
         * 注册个人常用审批语管理服务。
         *
         * @param phraseMapper 常用审批语持久层 Mapper
         * @return {@link WorkflowApprovalPhraseService}
         */
        @Bean
        @ConditionalOnMissingBean
        public WorkflowApprovalPhraseService workflowApprovalPhraseService(
                ExtWfApprovalPhraseMapper phraseMapper
        ) {
            return new WorkflowApprovalPhraseService(phraseMapper);
        }

        /**
         * 注册员工逻辑删除联动清理个人常用审批语监听器。
         *
         * @param approvalPhraseService 常用审批语服务
         * @return {@link WorkflowApprovalPhraseUserDeletedListener}
         */
        @Bean
        @ConditionalOnMissingBean
        public WorkflowApprovalPhraseUserDeletedListener workflowApprovalPhraseUserDeletedListener(
                WorkflowApprovalPhraseService approvalPhraseService
        ) {
            return new WorkflowApprovalPhraseUserDeletedListener(approvalPhraseService);
        }

        /**
         * 注册审批工作流跨扩展全局聚合检索提供者（类别 {@code WORKFLOW}）。
         *
         * @param taskRepository                 任务仓储
         * @param instanceRepository             实例仓储
         * @param tenantPropertiesProvider       多租户配置提供器
         * @param remoteExtensionServiceProvider 租户扩展套餐裁决提供器
         * @return {@link ExtWorkflowGlobalSearchProvider}
         */
        @Bean
        @ConditionalOnMissingBean
        public ExtWorkflowGlobalSearchProvider extWorkflowGlobalSearchProvider(
                WorkflowTaskRepository taskRepository,
                ProcessInstanceRepository instanceRepository,
                ObjectProvider<SolidTenantProperties> tenantPropertiesProvider,
                ObjectProvider<RemoteExtensionService> remoteExtensionServiceProvider
        ) {
            return new ExtWorkflowGlobalSearchProvider(
                    taskRepository,
                    instanceRepository,
                    tenantPropertiesProvider,
                    remoteExtensionServiceProvider
            );
        }
    }

    /**
     * 仅在工作流扩展启用时激活 Spring 定时调度，驱动草稿态孤儿附件低峰清理。
     */
    @Configuration(proxyBeanMethods = false)
    @EnableScheduling
    @ConditionalOnProperty(prefix = "ateng.solid.ext.workflow", name = "enabled", havingValue = "true")
    static class WorkflowSchedulingConfiguration {
    }
}
