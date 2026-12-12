package io.github.atengk.solid.ext.open.platform.listener;

import io.github.atengk.solid.common.constant.SolidConstants;
import io.github.atengk.solid.common.event.UserDeletedEvent;
import io.github.atengk.solid.common.spi.open.OpenWebhookEventPublisher;
import io.github.atengk.solid.ext.open.platform.support.BuiltinOpenWebhookEventDescriptor;
import lombok.RequiredArgsConstructor;
import org.springframework.context.event.EventListener;
import org.springframework.util.CollectionUtils;

import java.util.LinkedHashSet;
import java.util.Map;
import java.util.Set;

/**
 * 系统用户批量逻辑删除事件监听器，将 {@link UserDeletedEvent} 转换为零 PII 骨架的出站 Webhook 事件。
 * <p>
 * 依托 {@link OpenWebhookEventPublisher} 内置的事务 {@code afterCommit} 机制，
 * 保证仅在用户删除事务真正提交后才异步触发投递，事务回滚绝不外发幽灵事件。
 * </p>
 *
 * @author Ateng
 * @since 2026-12-12
 */
@RequiredArgsConstructor
public class OpenWebhookUserDeletedListener {

    private final OpenWebhookEventPublisher openWebhookEventPublisher;

    /**
     * 监听系统用户删除领域事件，为每个已删除用户发布严格仅包含 {@code userId} 文本主键的零 PII 骨架事件。
     *
     * @param event 用户删除领域事件
     */
    @EventListener
    public void onUserDeleted(UserDeletedEvent event) {
        if (event == null || CollectionUtils.isEmpty(event.getUserIds())) {
            return;
        }
        long tenantId = event.getTenantId() != null ? event.getTenantId() : SolidConstants.PLATFORM_TENANT_ID;
        Set<Long> uniqueUserIds = new LinkedHashSet<>(event.getUserIds().size());
        for (Long userId : event.getUserIds()) {
            if (userId != null && userId > 0L) {
                uniqueUserIds.add(userId);
            }
        }
        for (Long userId : uniqueUserIds) {
            openWebhookEventPublisher.publish(
                    tenantId,
                    BuiltinOpenWebhookEventDescriptor.EVENT_SYSTEM_USER_DELETED,
                    Map.of("userId", String.valueOf(userId))
            );
        }
    }
}
