package io.github.atengk.solid.common.spi.open;

import lombok.extern.slf4j.Slf4j;

/**
 * {@link OpenWebhookEventPublisher} 默认空实现，在开放平台扩展未启用或未装配持久化实现时提供零阻塞降级保障。
 *
 * @author Ateng
 * @since 2026-12-12
 */
@Slf4j
public class NoopOpenWebhookEventPublisher implements OpenWebhookEventPublisher {

    @Override
    public void publish(Long tenantId, String eventType, Object data) {
        log.debug("开放平台出站 Webhook 发布器未启用，已静默忽略事件: tenantId={}, eventType={}", tenantId, eventType);
    }

    @Override
    public void publish(Long tenantId, String eventId, String eventType, Object data) {
        log.debug(
                "开放平台出站 Webhook 发布器未启用，已静默忽略事件: tenantId={}, eventId={}, eventType={}",
                tenantId,
                eventId,
                eventType
        );
    }
}
