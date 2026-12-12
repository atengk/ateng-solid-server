package io.github.atengk.solid.common.autoconfigure;

import io.github.atengk.solid.common.spi.screen.NoopScreenMetricPublisher;
import io.github.atengk.solid.common.spi.screen.ScreenMetricPublisher;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.context.annotation.Bean;

/**
 * 共享公共域实时大屏默认降级自动装配，在扩展未启用或被物理裁剪时兜底提供 {@link NoopScreenMetricPublisher}。
 *
 * @author Ateng
 * @since 2026-12-12
 */
@AutoConfiguration
public class ScreenCommonAutoConfiguration {

    /**
     * 注册默认的空操作大屏指标推流器；当存在具体实现 Bean 时自动让位。
     *
     * @return {@link NoopScreenMetricPublisher} 实例
     */
    @Bean
    @ConditionalOnMissingBean(ScreenMetricPublisher.class)
    public ScreenMetricPublisher noopScreenMetricPublisher() {
        return new NoopScreenMetricPublisher();
    }
}
