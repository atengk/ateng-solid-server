package io.github.atengk.solid.common.spi.open;

import java.io.Serial;
import java.io.Serializable;

/**
 * 开放平台出站 Webhook 可订阅标准事件目录条目定义。
 *
 * @param eventType     事件类型唯一编码（如 {@code "system.user.deleted"}）
 * @param group         所属业务分组名称
 * @param label         管理台展示名称
 * @param description   事件触发时机与语义描述
 * @param samplePayload 标准事件载荷示例 JSON
 *
 * @author Ateng
 * @since 2026-12-12
 */
public record OpenWebhookEventDefinition(
        String eventType,
        String group,
        String label,
        String description,
        String samplePayload
) implements Serializable {

    @Serial
    private static final long serialVersionUID = 1L;
}
