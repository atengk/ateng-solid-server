package io.github.atengk.solid.ext.workspace.autoconfigure;

import com.fasterxml.jackson.databind.ObjectMapper;
import io.github.atengk.boot.flyway.spi.FlywayModuleRegistration;
import io.github.atengk.solid.common.properties.SolidTenantProperties;
import io.github.atengk.solid.common.spi.extension.ExtensionFlywayConventions;
import io.github.atengk.solid.common.spi.extension.SolidExtensionDescriptor;
import io.github.atengk.solid.common.spi.search.SolidGlobalSearchProvider;
import io.github.atengk.solid.ext.workspace.controller.WorkspaceDirectoryController;
import io.github.atengk.solid.ext.workspace.controller.WorkspaceGlobalSearchController;
import io.github.atengk.solid.ext.workspace.controller.WorkspaceSyncController;
import io.github.atengk.solid.ext.workspace.listener.WorkspaceUserDeletedListener;
import io.github.atengk.solid.ext.workspace.mapper.ExtWsNoteMapper;
import io.github.atengk.solid.ext.workspace.mapper.ExtWsSnippetMapper;
import io.github.atengk.solid.ext.workspace.mapper.ExtWsSyncCursorMapper;
import io.github.atengk.solid.ext.workspace.mapper.ExtWsTodoMapper;
import io.github.atengk.solid.ext.workspace.properties.SolidExtWorkspaceProperties;
import io.github.atengk.solid.ext.workspace.search.WorkspaceColleagueGlobalSearchProvider;
import io.github.atengk.solid.ext.workspace.search.WorkspacePersonalGlobalSearchProvider;
import io.github.atengk.solid.ext.workspace.service.WorkspaceDirectoryService;
import io.github.atengk.solid.ext.workspace.service.WorkspaceGlobalSearchService;
import io.github.atengk.solid.ext.workspace.service.WorkspaceSyncService;
import io.github.atengk.solid.ext.workspace.support.ExtWorkspaceAccessSupport;
import io.github.atengk.solid.system.api.service.RemoteExtensionService;
import io.github.atengk.solid.system.api.service.RemotePermissionService;
import io.github.atengk.solid.system.api.service.RemoteRecipientService;
import org.mybatis.spring.annotation.MapperScan;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnClass;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Import;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * 个人效率工作空间扩展（{@code ext-workspace}）自动装配：负责单开关零装配隔离、
 * 非租户套餐门控能力声明、独立双库 Flyway {@code 290} 迁移、Local-First 增量同步服务及离职物理清理监听注册。
 *
 * @author Ateng
 * @since 2026-12-30
 */
@AutoConfiguration(afterName = "com.baomidou.mybatisplus.autoconfigure.MybatisPlusAutoConfiguration")
@EnableConfigurationProperties(SolidExtWorkspaceProperties.class)
public class ExtWorkspaceAutoConfiguration {

    /**
     * 扩展唯一标识
     */
    public static final String EXTENSION_ID = "workspace";

    /**
     * 个人工作空间扩展独立 Flyway 迁移模块执行顺序（顺位 290）
     */
    public static final int WORKSPACE_FLYWAY_ORDER = ExtensionFlywayConventions.DEFAULT_MODULE_ORDER + 190;

    /**
     * 仅当 {@code ateng.solid.ext.workspace.enabled=true} 时装配持久层、增量同步服务、离职清理监听与控制器。
     */
    @Configuration(proxyBeanMethods = false)
    @ConditionalOnProperty(prefix = "ateng.solid.ext.workspace", name = "enabled", havingValue = "true")
    @MapperScan("io.github.atengk.solid.ext.workspace.mapper")
    @Import({
            WorkspaceSyncController.class,
            WorkspaceDirectoryController.class,
            WorkspaceGlobalSearchController.class
    })
    static class EnabledWorkspaceConfiguration {

        /**
         * 注册个人工作空间唯一能力描述符（{@code isTenantPackageGated = false}，
         * 确保零 {@code sys_menu} 种子下全部非平台业务租户员工开箱可用）。
         *
         * @return {@link SolidExtensionDescriptor}
         */
        @Bean
        public SolidExtensionDescriptor extWorkspaceDescriptor() {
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
         * 注册个人工作空间独立双库 Flyway 迁移模块（顺位 290，独立历史表 {@code flyway_schema_history_ext_workspace}）。
         *
         * @return {@link FlywayModuleRegistration}
         */
        @Bean
        @ConditionalOnClass(FlywayModuleRegistration.class)
        public FlywayModuleRegistration extWorkspaceFlywayRegistration() {
            return FlywayModuleRegistration.builder(ExtensionFlywayConventions.moduleName(EXTENSION_ID))
                    .locations(ExtensionFlywayConventions.migrationLocation(EXTENSION_ID))
                    .table(ExtensionFlywayConventions.historyTableName(EXTENSION_ID))
                    .baselineOnMigrate(true)
                    .baselineVersion(ExtensionFlywayConventions.DEFAULT_BASELINE_VERSION)
                    .order(WORKSPACE_FLYWAY_ORDER)
                    .build();
        }

        /**
         * 注册个人工作空间真实归属租户身份解析守卫（免疫超管跨租户观察态）。
         *
         * @param tenantPropertiesProvider 全局多租户配置提供器
         * @return 身份解析守卫 Bean
         */
        @Bean
        @ConditionalOnMissingBean
        public ExtWorkspaceAccessSupport extWorkspaceAccessSupport(
                ObjectProvider<SolidTenantProperties> tenantPropertiesProvider
        ) {
            return new ExtWorkspaceAccessSupport(tenantPropertiesProvider);
        }

        /**
         * 注册 Local-First 双向增量同步核心服务。
         *
         * @param noteMapper          便签持久层
         * @param todoMapper          待办持久层
         * @param snippetMapper       文本片段持久层
         * @param syncCursorMapper    个人单调游标持久层
         * @param properties          工作空间强类型配置
         * @param accessSupport       归属租户守卫
         * @param objectMapper        JSON 序列化器
         * @param transactionTemplate 编程式事务模板
         * @return 增量同步核心服务 Bean
         */
        @Bean
        @ConditionalOnMissingBean
        public WorkspaceSyncService workspaceSyncService(
                ExtWsNoteMapper noteMapper,
                ExtWsTodoMapper todoMapper,
                ExtWsSnippetMapper snippetMapper,
                ExtWsSyncCursorMapper syncCursorMapper,
                SolidExtWorkspaceProperties properties,
                ExtWorkspaceAccessSupport accessSupport,
                ObjectMapper objectMapper,
                TransactionTemplate transactionTemplate
        ) {
            return new WorkspaceSyncService(
                    noteMapper,
                    todoMapper,
                    snippetMapper,
                    syncCursorMapper,
                    properties,
                    accessSupport,
                    objectMapper,
                    transactionTemplate
            );
        }

        /**
         * 注册员工删除联动物理清理监听器。
         *
         * @param workspaceSyncService 增量同步核心服务
         * @return 离职物理清理监听器 Bean
         */
        @Bean
        @ConditionalOnMissingBean
        public WorkspaceUserDeletedListener workspaceUserDeletedListener(
                WorkspaceSyncService workspaceSyncService
        ) {
            return new WorkspaceUserDeletedListener(workspaceSyncService);
        }

        /**
         * 注册全员只读脱敏同事通讯录服务。
         *
         * @param remoteRecipientService 跨模块组织与同事脱敏查询服务
         * @param accessSupport          归属租户身份守卫
         * @return 脱敏同事通讯录服务 Bean
         */
        @Bean
        @ConditionalOnMissingBean
        public WorkspaceDirectoryService workspaceDirectoryService(
                RemoteRecipientService remoteRecipientService,
                ExtWorkspaceAccessSupport accessSupport
        ) {
            return new WorkspaceDirectoryService(remoteRecipientService, accessSupport);
        }

        /**
         * 注册同事通讯录全局聚合检索提供者（类别 {@code COLLEAGUE}，排序 {@code 5}）。
         *
         * @param remoteRecipientService 跨模块同事脱敏查询服务
         * @return 同事全局检索提供者 Bean
         */
        @Bean
        @ConditionalOnMissingBean
        public WorkspaceColleagueGlobalSearchProvider workspaceColleagueGlobalSearchProvider(
                RemoteRecipientService remoteRecipientService
        ) {
            return new WorkspaceColleagueGlobalSearchProvider(remoteRecipientService);
        }

        /**
         * 注册个人工作空间全局聚合检索提供者（类别 {@code WORKSPACE}，排序 {@code 50}）。
         *
         * @param noteMapper    便签持久层
         * @param todoMapper    待办持久层
         * @param snippetMapper 文本片段持久层
         * @return 个人工作空间全局检索提供者 Bean
         */
        @Bean
        @ConditionalOnMissingBean
        public WorkspacePersonalGlobalSearchProvider workspacePersonalGlobalSearchProvider(
                ExtWsNoteMapper noteMapper,
                ExtWsTodoMapper todoMapper,
                ExtWsSnippetMapper snippetMapper
        ) {
            return new WorkspacePersonalGlobalSearchProvider(noteMapper, todoMapper, snippetMapper);
        }

        /**
         * 注册基于 Java 21 虚拟线程的 6 源并发全局聚合检索编排服务。
         *
         * @param providersProvider               全局检索提供者集合提供器
         * @param remotePermissionServiceProvider 实时权限查询服务提供器
         * @param remoteExtensionServiceProvider  扩展与租户套餐查询服务提供器
         * @param tenantPropertiesProvider        全局多租户配置提供器
         * @param properties                      工作空间强类型配置
         * @param accessSupport                   归属租户身份守卫
         * @return 全局聚合检索服务 Bean
         */
        @Bean
        @ConditionalOnMissingBean
        public WorkspaceGlobalSearchService workspaceGlobalSearchService(
                ObjectProvider<SolidGlobalSearchProvider> providersProvider,
                ObjectProvider<RemotePermissionService> remotePermissionServiceProvider,
                ObjectProvider<RemoteExtensionService> remoteExtensionServiceProvider,
                ObjectProvider<SolidTenantProperties> tenantPropertiesProvider,
                SolidExtWorkspaceProperties properties,
                ExtWorkspaceAccessSupport accessSupport
        ) {
            return new WorkspaceGlobalSearchService(
                    providersProvider,
                    remotePermissionServiceProvider,
                    remoteExtensionServiceProvider,
                    tenantPropertiesProvider,
                    properties,
                    accessSupport
            );
        }
    }
}
