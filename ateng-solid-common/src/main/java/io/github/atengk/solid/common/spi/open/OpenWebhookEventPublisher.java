package io.github.atengk.solid.common.spi.open;

/**
 * 对外 Webhook 领域事件异步发布门面（扩展关闭或被物理裁剪时自动装配 {@code Noop} 空实现，零阻塞主业务）。
 *
 * @author Ateng
 * @since 2026-12-12
 */
public interface OpenWebhookEventPublisher {

    /**
     * 使用自动生成的 {@code eventId} 在指定租户上下文发布出站 Webhook 事件（事务内自动挂接 {@code afterCommit}）。
     *
     * @param tenantId  所属租户主键（平台默认租户为 {@code 0L}）
     * @param eventType 事件类型编码
     * @param data      业务载荷数据对象
     */
    void publish(Long tenantId, String eventType, Object data);

    /**
     * 使用调用方显式提供的全局唯一 {@code eventId} 在指定租户上下文发布出站 Webhook 事件（防重复投递）。
     *
     * @param tenantId  所属租户主键（平台默认租户为 {@code 0L}）
     * @param eventId   全局唯一事件标识
     * @param eventType 事件类型编码
     * @param data      业务载荷数据对象
     */
    void publish(Long tenantId, String eventId, String eventType, Object data);
}
