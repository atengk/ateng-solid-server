package io.github.atengk.solid.common.autoconfigure;

import io.github.atengk.solid.common.spi.open.NoopOpenWebhookEventPublisher;
import io.github.atengk.solid.common.spi.open.OpenWebhookEventPublisher;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.context.annotation.Bean;

/**
 * 共享公共域开放平台默认降级自动装配，在扩展未启用或被物理裁剪时兜底提供 {@link NoopOpenWebhookEventPublisher}。
 *
 * @author Ateng
 * @since 2026-12-12
 */
@AutoConfiguration
public class OpenPlatformCommonAutoConfiguration {

    /**
     * 注册默认的空操作出站 Webhook 事件发布器；当存在具体实现 Bean 时自动让位。
     *
     * @return {@link NoopOpenWebhookEventPublisher} 实例
     */
    @Bean
    @ConditionalOnMissingBean(OpenWebhookEventPublisher.class)
    public OpenWebhookEventPublisher noopOpenWebhookEventPublisher() {
        return new NoopOpenWebhookEventPublisher();
    }
}
