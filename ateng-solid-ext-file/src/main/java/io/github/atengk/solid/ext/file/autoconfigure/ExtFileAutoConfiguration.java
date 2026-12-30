package io.github.atengk.solid.ext.file.autoconfigure;

import com.fasterxml.jackson.databind.ObjectMapper;
import io.github.atengk.boot.flyway.spi.FlywayModuleRegistration;
import io.github.atengk.solid.common.spi.extension.ExtensionFlywayConventions;
import io.github.atengk.solid.common.spi.extension.SolidExtensionDescriptor;
import io.github.atengk.solid.ext.file.controller.ExtFileController;
import io.github.atengk.solid.ext.file.controller.ExtFilePersonalController;
import io.github.atengk.solid.ext.file.controller.ExtFileShareController;
import io.github.atengk.solid.ext.file.controller.ExtFileSharePublicController;
import io.github.atengk.solid.ext.file.controller.ExtFileUploadController;
import io.github.atengk.solid.ext.file.listener.ExtFileUserDeletedListener;
import io.github.atengk.solid.ext.file.properties.SolidExtFileProperties;
import io.github.atengk.solid.ext.file.search.ExtFileGlobalSearchProvider;
import io.github.atengk.solid.ext.file.service.ExtFileService;
import io.github.atengk.solid.ext.file.service.ExtFileShareService;
import io.github.atengk.solid.ext.file.service.ExtFileUploadService;
import io.github.atengk.solid.ext.file.session.DefaultFileUploadSessionStore;
import io.github.atengk.solid.ext.file.session.FileUploadSessionStore;
import io.github.atengk.solid.ext.file.support.ExtFileAccessControlSupport;
import io.github.atengk.solid.ext.file.support.ExtFileSecurityGuard;
import io.github.atengk.solid.ext.file.support.ExtFileShareVerifyGuard;
import org.mybatis.spring.annotation.MapperScan;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnClass;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.core.env.Environment;
import org.springframework.data.redis.core.StringRedisTemplate;

/**
 * 文件与附件管理扩展（{@code ext-file}）自动装配入口，受 {@code ateng.solid.ext.file.enabled=true} 条件守卫。
 *
 * @author Ateng
 * @since 2026-12-04
 */
@AutoConfiguration(afterName = "com.baomidou.mybatisplus.autoconfigure.MybatisPlusAutoConfiguration")
@ConditionalOnProperty(prefix = "ateng.solid.ext.file", name = "enabled", havingValue = "true")
@EnableConfigurationProperties(SolidExtFileProperties.class)
@MapperScan("io.github.atengk.solid.ext.file.mapper")
@Import({
        ExtFileAccessControlSupport.class,
        ExtFileShareVerifyGuard.class,
        ExtFileController.class,
        ExtFileUploadController.class,
        ExtFilePersonalController.class,
        ExtFileShareController.class,
        ExtFileSharePublicController.class,
        ExtFileService.class,
        ExtFileUploadService.class,
        ExtFileShareService.class,
        ExtFileUserDeletedListener.class,
        ExtFileGlobalSearchProvider.class
})
public class ExtFileAutoConfiguration {

    /**
     * 扩展唯一标识
     */
    public static final String EXTENSION_ID = "file";

    /**
     * 注册附件中心独立白名单与 8KB 魔数安全守卫。
     *
     * @param properties 扩展强类型配置
     * @return {@link ExtFileSecurityGuard}
     */
    @Bean
    @ConditionalOnMissingBean
    public ExtFileSecurityGuard extFileSecurityGuard(SolidExtFileProperties properties) {
        return new ExtFileSecurityGuard(properties);
    }

    /**
     * 注册高可用上传会话存储（Redis 启用态严格 Fail-Closed，离线无 Redis 态退回有界内存）。
     *
     * @param environmentProvider         环境配置提供者
     * @param stringRedisTemplateProvider Redis 模板提供者
     * @param objectMapperProvider        JSON 序列化器提供者
     * @return {@link FileUploadSessionStore}
     */
    @Bean
    @ConditionalOnMissingBean
    public FileUploadSessionStore fileUploadSessionStore(
            ObjectProvider<Environment> environmentProvider,
            ObjectProvider<StringRedisTemplate> stringRedisTemplateProvider,
            ObjectProvider<ObjectMapper> objectMapperProvider
    ) {
        ObjectMapper mapper = objectMapperProvider.getIfAvailable(ObjectMapper::new);
        return new DefaultFileUploadSessionStore(environmentProvider, stringRedisTemplateProvider, mapper);
    }

    /**
     * 注册 {@code file} 扩展描述符，声明登录后可见且开启多租户时受租户套餐门控约束。
     *
     * @return {@link SolidExtensionDescriptor}
     */
    @Bean
    public SolidExtensionDescriptor extFileExtensionDescriptor() {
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
     * 注册同库多方言独立 Flyway 迁移模块（历史表 {@code flyway_schema_history_ext_file} 自动免除多租户拦截）。
     *
     * @return {@link FlywayModuleRegistration}
     */
    @Bean
    @ConditionalOnClass(FlywayModuleRegistration.class)
    public FlywayModuleRegistration extFileFlywayRegistration() {
        return FlywayModuleRegistration.builder(ExtensionFlywayConventions.moduleName(EXTENSION_ID))
                .locations(ExtensionFlywayConventions.migrationLocation(EXTENSION_ID))
                .table(ExtensionFlywayConventions.historyTableName(EXTENSION_ID))
                .baselineOnMigrate(true)
                .baselineVersion(ExtensionFlywayConventions.DEFAULT_BASELINE_VERSION)
                .order(ExtensionFlywayConventions.DEFAULT_MODULE_ORDER)
                .build();
    }
}
