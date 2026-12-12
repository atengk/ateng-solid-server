package io.github.atengk.solid.common.spi.open;

import java.util.List;

/**
 * 供业务或扩展模块声明允许外部订阅的标准化出站 Webhook 事件目录 SPI。
 *
 * @author Ateng
 * @since 2026-12-12
 */
public interface OpenWebhookEventDescriptor {

    /**
     * 返回当前模块可发布的 Webhook 事件定义列表；无声明时必须返回空集合而非 {@code null}。
     *
     * @return 事件定义只读列表
     */
    List<OpenWebhookEventDefinition> getEventDefinitions();
}
