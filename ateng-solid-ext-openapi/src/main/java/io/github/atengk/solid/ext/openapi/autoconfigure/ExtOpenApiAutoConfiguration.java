package io.github.atengk.solid.ext.openapi.autoconfigure;

import io.github.atengk.solid.common.spi.extension.SolidExtensionDescriptor;
import io.github.atengk.solid.ext.openapi.group.ExtOpenApiGroupedOpenApiPostProcessor;
import io.github.atengk.solid.ext.openapi.properties.SolidExtOpenApiProperties;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.AutoConfigureBefore;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;

/**
 * 开发期接口文档可插拔扩展自动装配（仅在开启时注册单体前端可见能力描述符与非空分组处理器）。
 *
 * @author Ateng
 * @since 2026-12-06
 */
@AutoConfiguration
@AutoConfigureBefore(name = "io.github.atengk.boot.openapi.autoconfigure.OpenApiAutoConfiguration")
@EnableConfigurationProperties(SolidExtOpenApiProperties.class)
@ConditionalOnProperty(prefix = "ateng.solid.ext.openapi", name = "enabled", havingValue = "true")
public class ExtOpenApiAutoConfiguration {

    /**
     * 扩展唯一标识
     */
    public static final String EXTENSION_ID = "openapi";

    /**
     * 注册开发期接口文档扩展能力描述符（仅在单体非生产模式下由认证域向前端返回 {@code "openapi"}）。
     *
     * @return 单体独占开发期扩展描述符
     */
    @Bean
    @ConditionalOnMissingBean(name = "extOpenApiDescriptor")
    public SolidExtensionDescriptor extOpenApiDescriptor() {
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
                return true;
            }

            @Override
            public boolean isTenantPackageGated() {
                return false;
            }
        };
    }

    /**
     * 注册非空动态文档分组后置处理器。
     *
     * @return 分组后置处理器 Bean
     */
    @Bean
    @ConditionalOnMissingBean
    public static ExtOpenApiGroupedOpenApiPostProcessor extOpenApiGroupedOpenApiPostProcessor() {
        return new ExtOpenApiGroupedOpenApiPostProcessor();
    }
}
