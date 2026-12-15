package io.github.atengk.solid.ext.sso.server.auth.listener;

import io.github.atengk.boot.oauth2.server.spi.OAuth2TokenStore;
import io.github.atengk.solid.common.spi.auth.AuthPostLogoutHook;
import lombok.RequiredArgsConstructor;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.core.Ordered;

import java.time.Clock;

/**
 * 认证协议侧登出后置协作钩子：响应 6 类主动登出与管理员/状态变更强退事件，
 * 立即在当前节点吊销目标用户在该归属租户下的全部活跃 OAuth2/OIDC 令牌家族。
 *
 * @author Ateng
 * @since 2026-12-15
 */
@RequiredArgsConstructor
public class SsoAuthPostLogoutHook implements AuthPostLogoutHook, Ordered {

    private final ObjectProvider<OAuth2TokenStore> tokenStoreProvider;
    private final ObjectProvider<Clock> clockProvider;

    @Override
    public int getOrder() {
        return Ordered.LOWEST_PRECEDENCE - 60;
    }

    @Override
    public void afterLogout(Long ownerTenantId, Long userId, String reason) {
        if (ownerTenantId == null || userId == null) {
            return;
        }
        OAuth2TokenStore tokenStore = tokenStoreProvider.getIfAvailable();
        if (tokenStore == null) {
            return;
        }
        Clock clock = clockProvider.getIfAvailable(Clock::systemUTC);
        tokenStore.revokeTokenFamiliesBySubject(
                String.valueOf(userId),
                String.valueOf(ownerTenantId),
                null,
                clock.instant()
        );
    }
}
