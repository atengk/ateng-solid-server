package io.github.atengk.solid.common.autoconfigure;

import io.github.atengk.solid.common.spi.i18n.NoopSolidI18nTranslator;
import io.github.atengk.solid.common.spi.i18n.SolidI18nTranslator;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.context.annotation.Bean;

/**
 * 共享公共域动态翻译口默认降级自动装配，在 {@code ext-i18n} 未启用或被物理裁剪时兜底提供 {@link NoopSolidI18nTranslator}。
 *
 * @author Ateng
 * @since 2026-12-17
 */
@AutoConfiguration
public class I18nCommonAutoConfiguration {

    /**
     * 注册默认的空操作动态翻译口；当存在真实实现 Bean 时自动让位。
     *
     * @return {@link NoopSolidI18nTranslator} 实例
     */
    @Bean
    @ConditionalOnMissingBean(SolidI18nTranslator.class)
    public SolidI18nTranslator noopSolidI18nTranslator() {
        return new NoopSolidI18nTranslator();
    }
}
