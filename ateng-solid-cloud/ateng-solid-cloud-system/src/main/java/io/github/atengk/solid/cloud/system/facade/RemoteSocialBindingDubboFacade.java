package io.github.atengk.solid.cloud.system.facade;

import io.github.atengk.boot.core.exception.BusinessException;
import io.github.atengk.solid.ext.auth.social.api.command.BindSocialAccountCommand;
import io.github.atengk.solid.ext.auth.social.api.command.TouchSocialLoginCommand;
import io.github.atengk.solid.ext.auth.social.api.dto.SocialBindingDTO;
import io.github.atengk.solid.ext.auth.social.api.result.ExtAuthSocialResultCode;
import io.github.atengk.solid.ext.auth.social.api.service.RemoteSocialBindingService;
import lombok.RequiredArgsConstructor;
import org.apache.dubbo.config.annotation.DubboService;
import org.springframework.beans.factory.ObjectProvider;

/**
 * 社交账号绑定远程服务 Dubbo 3 Triple 薄门面，仅 1:1 委托至可选的 {@link RemoteSocialBindingService} 持久化实现；
 * 当扩展未启用导致本地未装配存储实现时保持可正常启动，并在跨壳误调用时 Fail-Closed 抛出 {@code 113001}。
 *
 * @author Ateng
 * @since 2026-12-08
 */
@DubboService
@RequiredArgsConstructor
public class RemoteSocialBindingDubboFacade implements RemoteSocialBindingService {

    private final ObjectProvider<RemoteSocialBindingService> delegateProvider;

    @Override
    public SocialBindingDTO findByIdentity(
            Long tenantId,
            String providerKey,
            String externalScope,
            String externalUserId
    ) {
        return requireDelegate().findByIdentity(tenantId, providerKey, externalScope, externalUserId);
    }

    @Override
    public SocialBindingDTO bind(BindSocialAccountCommand command) {
        return requireDelegate().bind(command);
    }

    @Override
    public void touchLoginSnapshot(TouchSocialLoginCommand command) {
        requireDelegate().touchLoginSnapshot(command);
    }

    private RemoteSocialBindingService requireDelegate() {
        RemoteSocialBindingService delegate = delegateProvider.orderedStream()
                .filter(candidate -> candidate != this && !(candidate instanceof RemoteSocialBindingDubboFacade))
                .findFirst()
                .orElse(null);
        if (delegate == null) {
            throw new BusinessException(
                    ExtAuthSocialResultCode.SOCIAL_EXTENSION_DISABLED,
                    "社交登录服务未启用或跨服务配置不一致"
            );
        }
        return delegate;
    }
}
