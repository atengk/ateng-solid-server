package io.github.atengk.solid.ext.auth.mfa.storage.autoconfigure;

import io.github.atengk.boot.flyway.spi.FlywayModuleRegistration;
import io.github.atengk.solid.common.spi.extension.ExtensionFlywayConventions;
import io.github.atengk.solid.common.spi.extension.SolidExtensionDescriptor;
import io.github.atengk.solid.ext.auth.mfa.api.properties.SolidExtAuthMfaProperties;
import io.github.atengk.solid.ext.auth.mfa.storage.controller.MfaAdminController;
import io.github.atengk.solid.ext.auth.mfa.storage.controller.MfaPersonalController;
import io.github.atengk.solid.ext.auth.mfa.storage.guard.ExtAuthMfaStorageProdFailFastGuard;
import io.github.atengk.solid.ext.auth.mfa.storage.listener.MfaUserDeletedListener;
import io.github.atengk.solid.ext.auth.mfa.storage.service.MfaAdminService;
import io.github.atengk.solid.ext.auth.mfa.storage.service.MfaCredentialStorageService;
import io.github.atengk.solid.ext.auth.mfa.storage.service.MfaPersonalService;
import io.github.atengk.solid.ext.auth.mfa.storage.support.MfaBindSessionStore;
import io.github.atengk.solid.ext.auth.mfa.storage.support.MfaSensitiveOpLimiter;
import io.github.atengk.solid.ext.auth.mfa.storage.support.MfaStorageAccessSupport;
import org.mybatis.spring.annotation.MapperScan;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnClass;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;

/**
 * {@code ext-auth-mfa-storage} 多因素认证持久化、个人中心与管理台自动装配入口。
 * <p>
 * 仅在 {@code ateng.solid.ext.auth-mfa.enabled=true} 时生效，可在单体壳（{@code bootstrap}）
 * 与微服务系统壳（{@code cloud-system}）同源复用，并按规范顺位注册双库独立 Flyway 迁移模块。
 * </p>
 *
 * @author Ateng
 * @since 2026-12-11
 */
@AutoConfiguration(afterName = {
        "com.baomidou.mybatisplus.autoconfigure.MybatisPlusAutoConfiguration",
        "io.github.atengk.boot.mfa.autoconfigure.AtengMfaAutoConfiguration",
        "io.github.atengk.solid.ext.auth.mfa.auth.autoconfigure.ExtAuthMfaAuthAutoConfiguration"
})
@ConditionalOnProperty(prefix = "ateng.solid.ext.auth-mfa", name = "enabled", havingValue = "true")
@EnableConfigurationProperties(SolidExtAuthMfaProperties.class)
@MapperScan("io.github.atengk.solid.ext.auth.mfa.storage.mapper")
@Import({
        MfaStorageAccessSupport.class,
        MfaBindSessionStore.class,
        MfaSensitiveOpLimiter.class,
        ExtAuthMfaStorageProdFailFastGuard.class,
        MfaCredentialStorageService.class,
        MfaPersonalService.class,
        MfaAdminService.class,
        MfaUserDeletedListener.class,
        MfaPersonalController.class,
        MfaAdminController.class
})
public class ExtAuthMfaStorageAutoConfiguration {

    /**
     * 扩展唯一标识
     */
    public static final String EXTENSION_ID = "auth-mfa";

    /**
     * MFA 模块独立 Flyway 迁移执行顺位
     */
    public static final int AUTH_MFA_FLYWAY_ORDER = ExtensionFlywayConventions.DEFAULT_MODULE_ORDER + 40;

    /**
     * 注册同库双生态独立 Flyway 迁移模块（历史表 {@code flyway_schema_history_ext_auth_mfa} 自动免租户过滤；
     * 业务表 {@code ext_user_mfa} 与 {@code ext_user_mfa_recovery} 保持受行级多租户拦截器隔离）。
     *
     * @return {@link FlywayModuleRegistration}
     */
    @Bean
    @ConditionalOnClass(FlywayModuleRegistration.class)
    public FlywayModuleRegistration extAuthMfaFlywayRegistration() {
        return FlywayModuleRegistration.builder(ExtensionFlywayConventions.moduleName(EXTENSION_ID))
                .locations(ExtensionFlywayConventions.migrationLocation(EXTENSION_ID))
                .table(ExtensionFlywayConventions.historyTableName(EXTENSION_ID))
                .baselineOnMigrate(true)
                .baselineVersion(ExtensionFlywayConventions.DEFAULT_BASELINE_VERSION)
                .order(AUTH_MFA_FLYWAY_ORDER)
                .build();
    }

    /**
     * 注册系统壳与持久化切片对齐的 {@code auth-mfa} 扩展能力描述符兜底 Bean：
     * 单体 {@code bootstrap} 中认证切片先注册同名 Bean 并跳过本实现；
     * 微服务 {@code cloud-system} 独立进程中由本实现向 {@code ExtensionMenuSupport}
     * 与 {@code RemoteExtensionService} 宣告扩展已启用，防止菜单 {@code 54000~54002} 授权被拒（{@code 102006}）。
     *
     * @return {@link SolidExtensionDescriptor}
     */
    @Bean
    @ConditionalOnMissingBean(name = "extAuthMfaDescriptor")
    public SolidExtensionDescriptor extAuthMfaDescriptor() {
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
}
