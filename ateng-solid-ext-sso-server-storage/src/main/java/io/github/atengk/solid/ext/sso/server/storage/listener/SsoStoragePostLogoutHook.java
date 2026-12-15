package io.github.atengk.solid.ext.sso.server.storage.listener;

import io.github.atengk.solid.common.spi.auth.AuthPostLogoutHook;
import io.github.atengk.solid.ext.sso.server.api.event.SsoRuntimeSyncEvent;
import io.github.atengk.solid.ext.sso.server.storage.support.SsoRuntimeSyncPublisher;
import lombok.RequiredArgsConstructor;
import org.springframework.core.Ordered;

/**
 * 存储侧登出后置协作钩子：在系统壳（{@code cloud-system}）或单体壳发生用户停用/删人/改密/租户停用强退时，
 * 通过 Redis Pub/Sub 广播 {@code SUBJECT_REVOKE} 通知认证协议节点级联吊销活跃 SSO 令牌家族。
 *
 * @author Ateng
 * @since 2026-12-15
 */
@RequiredArgsConstructor
public class SsoStoragePostLogoutHook implements AuthPostLogoutHook, Ordered {

    private final SsoRuntimeSyncPublisher runtimeSyncPublisher;

    @Override
    public int getOrder() {
        return Ordered.LOWEST_PRECEDENCE - 50;
    }

    @Override
    public void afterLogout(Long ownerTenantId, Long userId, String reason) {
        if (ownerTenantId == null || userId == null) {
            return;
        }
        runtimeSyncPublisher.publish(SsoRuntimeSyncEvent.subjectRevoke(ownerTenantId, userId));
    }
}
