package io.github.atengk.solid.ext.auditdiff.autoconfigure;

import com.fasterxml.jackson.databind.ObjectMapper;
import io.github.atengk.boot.auditdiff.properties.AuditDiffProperties;
import io.github.atengk.boot.auditdiff.spi.AuditDiffOperatorProvider;
import io.github.atengk.boot.auditdiff.spi.AuditDiffStorageProvider;
import io.github.atengk.boot.auditdiff.spi.DiffFieldRedactor;
import io.github.atengk.boot.auditdiff.template.AuditDiffTemplate;
import io.github.atengk.boot.flyway.spi.FlywayModuleRegistration;
import io.github.atengk.solid.common.properties.SolidTenantProperties;
import io.github.atengk.solid.common.spi.audit.AuditDiffBizTypeProvider;
import io.github.atengk.solid.common.spi.audit.AuditDiffBizTypes;
import io.github.atengk.solid.common.spi.audit.AuditDiffService;
import io.github.atengk.solid.common.spi.extension.ExtensionFlywayConventions;
import io.github.atengk.solid.common.spi.extension.SolidExtensionDescriptor;
import io.github.atengk.solid.ext.auditdiff.controller.AuditDiffQueryController;
import io.github.atengk.solid.ext.auditdiff.engine.AuditDiffItemAssembler;
import io.github.atengk.solid.ext.auditdiff.engine.AuditDiffServiceImpl;
import io.github.atengk.solid.ext.auditdiff.engine.ExtAuditDiffStorageProvider;
import io.github.atengk.solid.ext.auditdiff.engine.SolidAuditDiffOperatorProvider;
import io.github.atengk.solid.ext.auditdiff.engine.SysConfigDiffFieldRedactor;
import io.github.atengk.solid.ext.auditdiff.guard.ExtAuditDiffProdFailFastGuard;
import io.github.atengk.solid.ext.auditdiff.mapper.ExtAuditDiffMapper;
import io.github.atengk.solid.ext.auditdiff.properties.SolidExtAuditDiffProperties;
import io.github.atengk.solid.ext.auditdiff.scheduler.AuditDiffCleanupLock;
import io.github.atengk.solid.ext.auditdiff.scheduler.AuditDiffCleanupScheduler;
import io.github.atengk.solid.ext.auditdiff.scheduler.RedisAuditDiffCleanupLock;
import io.github.atengk.solid.ext.auditdiff.service.AuditDiffQueryService;
import org.mybatis.spring.annotation.MapperScan;
import org.springframework.beans.factory.ListableBeanFactory;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnClass;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Import;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.core.env.Environment;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.scheduling.annotation.EnableScheduling;

import java.time.Clock;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * {@code ext-audit-diff} 字段级数据变更 Diff 审计扩展自动装配入口。
 * <p>
 * 默认关闭时仅绑定配置属性（并经由 {@code ExtAuditDiffEnvironmentPostProcessor} 自动关闭底层
 * {@code ateng.boot.audit-diff} 引擎），不装配任何控制器、持久层 Mapper、Flyway 迁移、定时器或真实服务
 * （公共核维持 {@code NoopAuditDiffService}）；启用后同源装配至 {@code bootstrap} 与 {@code cloud-system}，
 * 按顺位 {@code 200} 注册独立双库 Flyway 迁移，绝不向 {@code TenantIgnoreTableProvider} 注册受行级隔离的
 * {@code ext_audit_diff}。
 * </p>
 *
 * @author Ateng
 * @since 2026-12-15
 */
@AutoConfiguration(
        beforeName = {
                "io.github.atengk.solid.common.autoconfigure.AuditDiffCommonAutoConfiguration",
                "io.github.atengk.boot.auditdiff.autoconfigure.AtengAuditDiffAutoConfiguration"
        },
        afterName = {
                "com.baomidou.mybatisplus.autoconfigure.MybatisPlusAutoConfiguration",
                "org.springframework.boot.autoconfigure.data.redis.RedisAutoConfiguration",
                "io.github.atengk.boot.redis.autoconfigure.AtengRedisAutoConfiguration"
        }
)
@EnableConfigurationProperties(SolidExtAuditDiffProperties.class)
public class ExtAuditDiffAutoConfiguration {

    /**
     * 扩展唯一标识（与权限前缀 {@code ext:audit-diff:*}、配置前缀一致）
     */
    public static final String EXTENSION_ID = "audit-diff";

    /**
     * 字段级变更审计独立 Flyway 迁移顺位
     */
    public static final int AUDIT_DIFF_FLYWAY_ORDER = ExtensionFlywayConventions.DEFAULT_MODULE_ORDER + 100;

    /**
     * 扩展开启态全量运行时装配（默认关闭态零开销、零端点、零建表）。
     */
    @Configuration(proxyBeanMethods = false)
    @ConditionalOnProperty(prefix = "ateng.solid.ext.audit-diff", name = "enabled", havingValue = "true")
    @MapperScan("io.github.atengk.solid.ext.auditdiff.mapper")
    @Import(AuditDiffQueryController.class)
    static class EnabledAuditDiffConfiguration {

        /**
         * 注册字段变更审计同库双生态独立 Flyway 迁移模块（执行顺位 {@code 200}）。
         *
         * @return {@link FlywayModuleRegistration}
         */
        @Bean
        @ConditionalOnClass(FlywayModuleRegistration.class)
        public FlywayModuleRegistration extAuditDiffFlywayRegistration() {
            return FlywayModuleRegistration.builder(ExtensionFlywayConventions.moduleName(EXTENSION_ID))
                    .locations(ExtensionFlywayConventions.migrationLocation(EXTENSION_ID))
                    .table(ExtensionFlywayConventions.historyTableName(EXTENSION_ID))
                    .baselineOnMigrate(true)
                    .baselineVersion(ExtensionFlywayConventions.DEFAULT_BASELINE_VERSION)
                    .order(AUDIT_DIFF_FLYWAY_ORDER)
                    .build();
        }

        /**
         * 注册字段变更审计扩展能力描述符 Bean（受租户套餐门禁约束、不向登录前暴露、双形态前端可见）。
         *
         * @return {@link SolidExtensionDescriptor}
         */
        @Bean
        @ConditionalOnMissingBean(name = "extAuditDiffDescriptor")
        public SolidExtensionDescriptor extAuditDiffDescriptor() {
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
         * 注册核心 10 项系统治理域标准业务类型元数据提供器。
         *
         * @return {@link AuditDiffBizTypeProvider}
         */
        @Bean
        @Order(Ordered.HIGHEST_PRECEDENCE)
        public AuditDiffBizTypeProvider builtInAuditDiffBizTypeProvider() {
            Map<String, String> builtIn = new LinkedHashMap<>(10);
            builtIn.put(AuditDiffBizTypes.SYS_USER, "用户");
            builtIn.put(AuditDiffBizTypes.SYS_ROLE, "角色");
            builtIn.put(AuditDiffBizTypes.SYS_MENU, "菜单");
            builtIn.put(AuditDiffBizTypes.SYS_DEPT, "部门");
            builtIn.put(AuditDiffBizTypes.SYS_POST, "岗位");
            builtIn.put(AuditDiffBizTypes.SYS_TENANT, "租户");
            builtIn.put(AuditDiffBizTypes.SYS_TENANT_PACKAGE, "租户套餐");
            builtIn.put(AuditDiffBizTypes.SYS_CONFIG, "系统参数");
            builtIn.put(AuditDiffBizTypes.SYS_DICT_TYPE, "字典类型");
            builtIn.put(AuditDiffBizTypes.SYS_DICT_DATA, "字典数据");
            Map<String, String> immutableBuiltIn = Collections.unmodifiableMap(builtIn);
            return () -> immutableBuiltIn;
        }

        /**
         * 注册系统参数动态条件遮蔽钩子（防线 3）。
         *
         * @param properties 审计扩展配置属性
         * @return {@link SysConfigDiffFieldRedactor}
         */
        @Bean
        @ConditionalOnMissingBean(name = "sysConfigDiffFieldRedactor")
        public DiffFieldRedactor sysConfigDiffFieldRedactor(SolidExtAuditDiffProperties properties) {
            return new SysConfigDiffFieldRedactor(properties);
        }

        /**
         * 注册操作人身份与代理态快照解析 SPI 实现。
         *
         * @return {@link SolidAuditDiffOperatorProvider}
         */
        @Bean
        @ConditionalOnMissingBean(AuditDiffOperatorProvider.class)
        public AuditDiffOperatorProvider auditDiffOperatorProvider() {
            return new SolidAuditDiffOperatorProvider();
        }

        /**
         * 注册 {@code ext_audit_diff} 单表持久化存储器实现。
         *
         * @param mapper               变更审计 Mapper
         * @param objectMapperProvider JSON 序列化器提供器
         * @param clockProvider        可选时钟提供器
         * @return {@link ExtAuditDiffStorageProvider}
         */
        @Bean
        @ConditionalOnMissingBean(AuditDiffStorageProvider.class)
        public AuditDiffStorageProvider auditDiffStorageProvider(
                ExtAuditDiffMapper mapper,
                ObjectProvider<ObjectMapper> objectMapperProvider,
                ObjectProvider<Clock> clockProvider
        ) {
            return new ExtAuditDiffStorageProvider(
                    mapper,
                    objectMapperProvider.getIfAvailable(ObjectMapper::new),
                    clockProvider.getIfAvailable(Clock::systemDefaultZone)
            );
        }

        /**
         * 注册公共 SPI 真实字段变更审计服务（覆盖公共核 {@code NoopAuditDiffService}）。
         *
         * @param properties             扩展配置属性
         * @param templateProvider       底座 Diff 模板提供器
         * @param bootPropertiesProvider 底座 Diff 配置属性提供器
         * @return {@link AuditDiffServiceImpl}
         */
        @Bean
        @ConditionalOnMissingBean(AuditDiffService.class)
        public AuditDiffService auditDiffService(
                SolidExtAuditDiffProperties properties,
                ObjectProvider<AuditDiffTemplate> templateProvider,
                ObjectProvider<AuditDiffProperties> bootPropertiesProvider
        ) {
            return new AuditDiffServiceImpl(properties, templateProvider, bootPropertiesProvider);
        }

        /**
         * 注册详情出参集合芯片归并与纵深脱敏组装器。
         *
         * @param objectMapperProvider JSON 序列化器提供器
         * @return {@link AuditDiffItemAssembler}
         */
        @Bean
        @ConditionalOnMissingBean
        public AuditDiffItemAssembler auditDiffItemAssembler(ObjectProvider<ObjectMapper> objectMapperProvider) {
            return new AuditDiffItemAssembler(objectMapperProvider.getIfAvailable(ObjectMapper::new));
        }

        /**
         * 注册工作租户强隔离只读查询服务。
         *
         * @param mapper                   变更审计 Mapper
         * @param properties               扩展配置属性
         * @param tenantPropertiesProvider 多租户总开关提供器
         * @param bizTypeProviders         业务类型元数据提供器集合
         * @param itemAssembler            详情出参组装器
         * @return {@link AuditDiffQueryService}
         */
        @Bean
        @ConditionalOnMissingBean
        public AuditDiffQueryService auditDiffQueryService(
                ExtAuditDiffMapper mapper,
                SolidExtAuditDiffProperties properties,
                ObjectProvider<SolidTenantProperties> tenantPropertiesProvider,
                ObjectProvider<AuditDiffBizTypeProvider> bizTypeProviders,
                AuditDiffItemAssembler itemAssembler
        ) {
            return new AuditDiffQueryService(
                    mapper,
                    properties,
                    tenantPropertiesProvider,
                    bizTypeProviders,
                    itemAssembler
            );
        }

        /**
         * 类路径存在 {@code StringRedisTemplate} 时在 Bean 实例化阶段延迟解析清理分布式互斥锁（避免 {@code @ComponentScan} 提前求值）。
         */
        @Configuration(proxyBeanMethods = false)
        @ConditionalOnProperty(prefix = "ateng.solid.ext.audit-diff", name = "enabled", havingValue = "true")
        @ConditionalOnClass(name = "org.springframework.data.redis.core.StringRedisTemplate")
        static class RedisCleanupInfrastructureConfiguration {

            /**
             * 当分布式 Redis 激活且存在 {@link StringRedisTemplate} 时注册低峰清理分布式锁，否则返回 {@code null}。
             *
             * @param environmentProvider   环境配置提供器
             * @param redisTemplateProvider StringRedisTemplate 提供器
             * @return {@link AuditDiffCleanupLock}（未启用 Redis 时返回 {@code null}）
             */
            @Bean
            @ConditionalOnMissingBean(AuditDiffCleanupLock.class)
            public AuditDiffCleanupLock redisAuditDiffCleanupLock(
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
                StringRedisTemplate redisTemplate = redisTemplateProvider != null
                        ? redisTemplateProvider.getIfAvailable()
                        : null;
                return redisTemplate != null ? new RedisAuditDiffCleanupLock(redisTemplate) : null;
            }
        }

        /**
         * 注册每日 {@code 03:50} 低峰 ANSI 两步分批物理清理调度器。
         *
         * @param mapper              变更审计 Mapper
         * @param properties          扩展配置属性
         * @param cleanupLockProvider 可选分布式清理锁提供器
         * @param clockProvider       可选时钟提供器
         * @return {@link AuditDiffCleanupScheduler}
         */
        @Bean
        @ConditionalOnMissingBean
        public AuditDiffCleanupScheduler auditDiffCleanupScheduler(
                ExtAuditDiffMapper mapper,
                SolidExtAuditDiffProperties properties,
                ObjectProvider<AuditDiffCleanupLock> cleanupLockProvider,
                ObjectProvider<Clock> clockProvider
        ) {
            return new AuditDiffCleanupScheduler(
                    mapper,
                    properties,
                    cleanupLockProvider,
                    clockProvider.getIfAvailable(Clock::systemDefaultZone)
            );
        }

        /**
         * 注册生产环境启动期按需 {@code Fail-Fast} 防呆守卫（仅 {@code retention-days > 0} 时校验 Redis）。
         *
         * @param properties  扩展配置属性
         * @param environment Spring 环境
         * @param beanFactory 容器 Bean 工厂
         * @return {@link ExtAuditDiffProdFailFastGuard}
         */
        @Bean
        @ConditionalOnMissingBean
        public ExtAuditDiffProdFailFastGuard extAuditDiffProdFailFastGuard(
                SolidExtAuditDiffProperties properties,
                Environment environment,
                ListableBeanFactory beanFactory
        ) {
            return new ExtAuditDiffProdFailFastGuard(properties, environment, beanFactory);
        }
    }

    /**
     * 仅在字段变更审计扩展启用时激活 Spring 定时调度，驱动每日低峰分批物理清理。
     */
    @Configuration(proxyBeanMethods = false)
    @EnableScheduling
    @ConditionalOnProperty(prefix = "ateng.solid.ext.audit-diff", name = "enabled", havingValue = "true")
    static class AuditDiffSchedulingConfiguration {
    }
}
