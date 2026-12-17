package io.github.atengk.solid.common.autoconfigure;

import io.github.atengk.solid.common.spi.ai.NoopSolidAiService;
import io.github.atengk.solid.common.spi.ai.SolidAiService;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.context.annotation.Bean;

/**
 * 共享公共域 AI 服务口默认降级自动装配，在 {@code ext-ai} 未启用或被物理裁剪时兜底提供 {@link NoopSolidAiService}。
 *
 * @author Ateng
 * @since 2026-12-17
 */
@AutoConfiguration
public class AiCommonAutoConfiguration {

    /**
     * 注册默认的空操作 AI 服务门面；当存在真实实现 Bean 时自动让位。
     *
     * @return {@link NoopSolidAiService} 实例
     */
    @Bean
    @ConditionalOnMissingBean(SolidAiService.class)
    public SolidAiService noopSolidAiService() {
        return new NoopSolidAiService();
    }
}
