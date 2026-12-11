package io.github.atengk.solid.cloud.system.facade;

import io.github.atengk.boot.core.exception.BusinessException;
import io.github.atengk.solid.ext.auth.mfa.api.command.CompleteForcedMfaSetupCommand;
import io.github.atengk.solid.ext.auth.mfa.api.command.VerifyRecoveryCodeCommand;
import io.github.atengk.solid.ext.auth.mfa.api.command.VerifyTotpCommand;
import io.github.atengk.solid.ext.auth.mfa.api.dto.CompleteForcedMfaSetupResultDTO;
import io.github.atengk.solid.ext.auth.mfa.api.dto.MfaUserStatusDTO;
import io.github.atengk.solid.ext.auth.mfa.api.dto.MfaVerifyOutcomeDTO;
import io.github.atengk.solid.ext.auth.mfa.api.result.ExtAuthMfaResultCode;
import io.github.atengk.solid.ext.auth.mfa.api.service.RemoteMfaCredentialService;
import lombok.RequiredArgsConstructor;
import org.apache.dubbo.config.annotation.DubboService;
import org.springframework.beans.factory.ObjectProvider;

/**
 * MFA 多因素认证凭据远程服务 Dubbo 3 Triple 薄门面，仅 1:1 委托至可选的 {@link RemoteMfaCredentialService} 持久化实现；
 * 当扩展未启用导致本地未装配存储实现时保持可正常启动，并在跨壳误调用时 Fail-Closed 抛出 {@code 115001}。
 *
 * @author Ateng
 * @since 2026-12-11
 */
@DubboService
@RequiredArgsConstructor
public class RemoteMfaCredentialDubboFacade implements RemoteMfaCredentialService {

    private final ObjectProvider<RemoteMfaCredentialService> delegateProvider;

    @Override
    public MfaUserStatusDTO getStatus(Long tenantId, Long userId) {
        return requireDelegate().getStatus(tenantId, userId);
    }

    @Override
    public MfaVerifyOutcomeDTO verifyTotp(VerifyTotpCommand command) {
        return requireDelegate().verifyTotp(command);
    }

    @Override
    public MfaVerifyOutcomeDTO verifyAndConsumeRecoveryCode(VerifyRecoveryCodeCommand command) {
        return requireDelegate().verifyAndConsumeRecoveryCode(command);
    }

    @Override
    public CompleteForcedMfaSetupResultDTO completeForcedSetup(CompleteForcedMfaSetupCommand command) {
        return requireDelegate().completeForcedSetup(command);
    }

    private RemoteMfaCredentialService requireDelegate() {
        RemoteMfaCredentialService delegate = delegateProvider.orderedStream()
                .filter(candidate -> candidate != this && !(candidate instanceof RemoteMfaCredentialDubboFacade))
                .findFirst()
                .orElse(null);
        if (delegate == null) {
            throw new BusinessException(
                    ExtAuthMfaResultCode.MFA_EXTENSION_DISABLED,
                    "MFA 多因素认证服务未启用或跨服务配置不一致"
            );
        }
        return delegate;
    }
}
