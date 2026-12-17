package io.github.atengk.solid.ext.i18n.runtime.autoconfigure;

import io.github.atengk.boot.i18n.autoconfigure.AtengI18nAutoConfiguration;
import io.github.atengk.boot.i18n.properties.I18nProperties;
import io.github.atengk.boot.i18n.template.I18nTemplate;
import io.github.atengk.solid.common.spi.i18n.SolidI18nTranslator;
import io.github.atengk.solid.ext.i18n.runtime.guard.ExtI18nProdFailFastGuard;
import io.github.atengk.solid.ext.i18n.runtime.properties.SolidExtI18nProperties;
import io.github.atengk.solid.ext.i18n.runtime.translator.DynamicSolidI18nTranslator;
import org.springframework.beans.factory.ListableBeanFactory;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Primary;
import org.springframework.core.env.Environment;

/**
 * {@code ext-i18n-runtime} 后置自动装配，在 {@link AtengI18nAutoConfiguration} 就绪后、
 * {@code I18nCommonAutoConfiguration} 兜底前注册 {@link DynamicSolidI18nTranslator} 与生产启动守卫。
 *
 * @author Ateng
 * @since 2026-12-17
 */
@AutoConfiguration(
        after = AtengI18nAutoConfiguration.class,
        beforeName = "io.github.atengk.solid.common.autoconfigure.I18nCommonAutoConfiguration"
)
@ConditionalOnProperty(prefix = "ateng.solid.ext.i18n", name = "enabled", havingValue = "true")
@EnableConfigurationProperties(SolidExtI18nProperties.class)
public class ExtI18nRuntimeAutoConfiguration {

    /**
     * 注册主动态翻译口实现，替代 {@code ateng-solid-common} 默认的 {@code NoopSolidI18nTranslator}。
     *
     * @param i18nTemplate 底座国际化模板门面
     * @return {@link DynamicSolidI18nTranslator} 实例
     */
    @Bean
    @Primary
    @ConditionalOnBean(I18nTemplate.class)
    @ConditionalOnMissingBean(SolidI18nTranslator.class)
    public SolidI18nTranslator dynamicSolidI18nTranslator(I18nTemplate i18nTemplate) {
        return new DynamicSolidI18nTranslator(i18nTemplate);
    }

    /**
     * 注册生产环境多语言运行基线守卫（Cloud 态 Fail-Fast，单体态降级告警）。
     *
     * @param extProperties              多语言扩展配置属性
     * @param bootI18nPropertiesProvider 底座国际化属性提供器
     * @param environment                Spring 环境对象
     * @param beanFactory                Bean 工厂
     * @return {@link ExtI18nProdFailFastGuard} 实例
     */
    @Bean
    @ConditionalOnMissingBean
    public ExtI18nProdFailFastGuard extI18nProdFailFastGuard(
            SolidExtI18nProperties extProperties,
            ObjectProvider<I18nProperties> bootI18nPropertiesProvider,
            Environment environment,
            ListableBeanFactory beanFactory
    ) {
        return new ExtI18nProdFailFastGuard(extProperties, bootI18nPropertiesProvider, environment, beanFactory);
    }
}
