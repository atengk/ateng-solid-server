package io.github.atengk.solid.ext.auth.social.storage.autoconfigure;

import io.github.atengk.boot.flyway.spi.FlywayModuleRegistration;
import io.github.atengk.solid.common.spi.extension.ExtensionFlywayConventions;
import io.github.atengk.solid.ext.auth.social.storage.controller.SocialBindingController;
import io.github.atengk.solid.ext.auth.social.storage.listener.SocialBindingUserDeletedListener;
import io.github.atengk.solid.ext.auth.social.storage.service.SocialBindingStorageService;
import io.github.atengk.solid.ext.auth.social.storage.support.SocialBindingPersonalAccessSupport;
import org.mybatis.spring.annotation.MapperScan;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnClass;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;

/**
 * 社交 OAuth2/OIDC 扩展持久化切片（{@code ext-auth-social-storage}）自动装配入口，
 * 受 {@code ateng.solid.ext.auth-social.enabled=true} 条件守卫，可在单体壳与 Cloud 系统壳无 OAuth 密钥同源复用。
 *
 * @author Ateng
 * @since 2026-12-08
 */
@AutoConfiguration(afterName = "com.baomidou.mybatisplus.autoconfigure.MybatisPlusAutoConfiguration")
@ConditionalOnProperty(prefix = "ateng.solid.ext.auth-social", name = "enabled", havingValue = "true")
@MapperScan("io.github.atengk.solid.ext.auth.social.storage.mapper")
@Import({
        SocialBindingPersonalAccessSupport.class,
        SocialBindingStorageService.class,
        SocialBindingUserDeletedListener.class,
        SocialBindingController.class
})
public class ExtAuthSocialStorageAutoConfiguration {

    /**
     * 扩展唯一标识
     */
    public static final String EXTENSION_ID = "auth-social";

    /**
     * 社交绑定独立 Flyway 迁移模块执行顺位
     */
    public static final int AUTH_SOCIAL_FLYWAY_ORDER = ExtensionFlywayConventions.DEFAULT_MODULE_ORDER + 30;

    /**
     * 注册同库多方言独立 Flyway 迁移模块（历史表 {@code flyway_schema_history_ext_auth_social} 自动免租户过滤；
     * 业务表 {@code ext_user_social} 保持受多租户拦截器隔离）。
     *
     * @return {@link FlywayModuleRegistration}
     */
    @Bean
    @ConditionalOnClass(FlywayModuleRegistration.class)
    public FlywayModuleRegistration extAuthSocialFlywayRegistration() {
        return FlywayModuleRegistration.builder(ExtensionFlywayConventions.moduleName(EXTENSION_ID))
                .locations(ExtensionFlywayConventions.migrationLocation(EXTENSION_ID))
                .table(ExtensionFlywayConventions.historyTableName(EXTENSION_ID))
                .baselineOnMigrate(true)
                .baselineVersion(ExtensionFlywayConventions.DEFAULT_BASELINE_VERSION)
                .order(AUTH_SOCIAL_FLYWAY_ORDER)
                .build();
    }
}
