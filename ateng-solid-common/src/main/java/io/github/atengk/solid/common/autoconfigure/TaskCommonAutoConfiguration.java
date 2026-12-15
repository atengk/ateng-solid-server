package io.github.atengk.solid.common.autoconfigure;

import io.github.atengk.solid.common.spi.task.NoopSolidAsyncTaskSubmitter;
import io.github.atengk.solid.common.spi.task.SolidAsyncTaskSubmitter;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.context.annotation.Bean;

/**
 * 共享公共域异步任务提交门面默认兜底自动装配，在扩展未启用或被物理裁剪时注册 {@link NoopSolidAsyncTaskSubmitter}。
 *
 * @author Ateng
 * @since 2026-12-15
 */
@AutoConfiguration
public class TaskCommonAutoConfiguration {

    /**
     * 注册默认的空操作异步任务提交门面；当任务中心扩展启用并注册真实实现 Bean 时自动让位。
     *
     * @return {@link NoopSolidAsyncTaskSubmitter} 实例
     */
    @Bean
    @ConditionalOnMissingBean(SolidAsyncTaskSubmitter.class)
    public SolidAsyncTaskSubmitter noopSolidAsyncTaskSubmitter() {
        return new NoopSolidAsyncTaskSubmitter();
    }
}
