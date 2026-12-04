package io.github.atengk.solid.ext.file.autoconfigure;

import io.github.atengk.boot.flyway.spi.FlywayModuleRegistration;
import io.github.atengk.solid.common.spi.extension.ExtensionFlywayConventions;
import io.github.atengk.solid.common.spi.extension.SolidExtensionDescriptor;
import io.github.atengk.solid.ext.file.controller.ExtFileController;
import io.github.atengk.solid.ext.file.properties.SolidExtFileProperties;
import io.github.atengk.solid.ext.file.service.ExtFileService;
import org.mybatis.spring.annotation.MapperScan;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnClass;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;

/**
 * 文件与附件管理扩展（{@code ext-file}）自动装配入口，受 {@code ateng.solid.ext.file.enabled=true} 条件守卫。
 *
 * @author Ateng
 * @since 2026-12-04
 */
@AutoConfiguration
@ConditionalOnProperty(prefix = "ateng.solid.ext.file", name = "enabled", havingValue = "true")
@EnableConfigurationProperties(SolidExtFileProperties.class)
@MapperScan("io.github.atengk.solid.ext.file.mapper")
@Import({ExtFileController.class, ExtFileService.class})
public class ExtFileAutoConfiguration {

    /**
     * 扩展唯一标识
     */
    public static final String EXTENSION_ID = "file";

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
