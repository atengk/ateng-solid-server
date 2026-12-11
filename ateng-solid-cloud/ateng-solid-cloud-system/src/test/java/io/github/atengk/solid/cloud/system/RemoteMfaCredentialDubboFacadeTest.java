package io.github.atengk.solid.cloud.system;

import io.github.atengk.boot.core.exception.BusinessException;
import io.github.atengk.solid.cloud.system.facade.RemoteMfaCredentialDubboFacade;
import io.github.atengk.solid.ext.auth.mfa.api.command.CompleteForcedMfaSetupCommand;
import io.github.atengk.solid.ext.auth.mfa.api.command.VerifyRecoveryCodeCommand;
import io.github.atengk.solid.ext.auth.mfa.api.command.VerifyTotpCommand;
import io.github.atengk.solid.ext.auth.mfa.api.dto.CompleteForcedMfaSetupResultDTO;
import io.github.atengk.solid.ext.auth.mfa.api.dto.MfaUserStatusDTO;
import io.github.atengk.solid.ext.auth.mfa.api.dto.MfaVerifyOutcomeDTO;
import io.github.atengk.solid.ext.auth.mfa.api.result.ExtAuthMfaResultCode;
import io.github.atengk.solid.ext.auth.mfa.api.service.RemoteMfaCredentialService;
import org.apache.dubbo.config.annotation.DubboService;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.support.StaticListableBeanFactory;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoMoreInteractions;
import static org.mockito.Mockito.when;

/**
 * {@link RemoteMfaCredentialDubboFacade} 1:1 参数与返回值透传及未启用 Fail-Closed 门面单元测试。
 *
 * @author Ateng
 * @since 2026-12-11
 */
class RemoteMfaCredentialDubboFacadeTest {

    @Test
    @DisplayName("RemoteMfaCredentialDubboFacade 应标注 @DubboService 并 1:1 透传全部 4 个方法")
    void shouldDelegateAllFourMethodsOneToOne() {
        assertThat(RemoteMfaCredentialDubboFacade.class.isAnnotationPresent(DubboService.class)).isTrue();

        RemoteMfaCredentialService delegate = mock(RemoteMfaCredentialService.class);
        StaticListableBeanFactory beanFactory = new StaticListableBeanFactory();
        beanFactory.addBean("delegate", delegate);
        RemoteMfaCredentialDubboFacade facade = new RemoteMfaCredentialDubboFacade(
                beanFactory.getBeanProvider(RemoteMfaCredentialService.class)
        );
        beanFactory.addBean("facade", facade);

        MfaUserStatusDTO status = MfaUserStatusDTO.builder().enabled(true).remainingRecoveryCodes(8).build();
        when(delegate.getStatus(0L, 101L)).thenReturn(status);
        assertThat(facade.getStatus(0L, 101L)).isSameAs(status);
        verify(delegate).getStatus(0L, 101L);

        VerifyTotpCommand totpCmd = VerifyTotpCommand.builder().tenantId(0L).userId(101L).code("123456").build();
        MfaVerifyOutcomeDTO totpOutcome = MfaVerifyOutcomeDTO.success(7);
        when(delegate.verifyTotp(totpCmd)).thenReturn(totpOutcome);
        assertThat(facade.verifyTotp(totpCmd)).isSameAs(totpOutcome);
        verify(delegate).verifyTotp(totpCmd);

        VerifyRecoveryCodeCommand recoveryCmd = VerifyRecoveryCodeCommand.builder()
                .tenantId(0L).userId(101L).recoveryCode("AAAAA-BBBBB").build();
        MfaVerifyOutcomeDTO recoveryOutcome = MfaVerifyOutcomeDTO.success(6);
        when(delegate.verifyAndConsumeRecoveryCode(recoveryCmd)).thenReturn(recoveryOutcome);
        assertThat(facade.verifyAndConsumeRecoveryCode(recoveryCmd)).isSameAs(recoveryOutcome);
        verify(delegate).verifyAndConsumeRecoveryCode(recoveryCmd);

        CompleteForcedMfaSetupCommand forcedCmd = CompleteForcedMfaSetupCommand.builder()
                .tenantId(0L).userId(101L).totpSecret("JBSWY3DPEHPK3PXP").code("654321").build();
        CompleteForcedMfaSetupResultDTO forcedResult = CompleteForcedMfaSetupResultDTO.success(List.of("CCCCC-DDDDD"));
        when(delegate.completeForcedSetup(forcedCmd)).thenReturn(forcedResult);
        assertThat(facade.completeForcedSetup(forcedCmd)).isSameAs(forcedResult);
        verify(delegate).completeForcedSetup(forcedCmd);

        verifyNoMoreInteractions(delegate);
    }

    @Test
    @DisplayName("扩展未启用导致容器缺失持久化实现时 RemoteMfaCredentialDubboFacade 应过滤自身并抛出 115001")
    void shouldFailClosedWith115001WhenNoStorageDelegateAvailable() {
        StaticListableBeanFactory emptyFactory = new StaticListableBeanFactory();
        RemoteMfaCredentialDubboFacade facade = new RemoteMfaCredentialDubboFacade(
                emptyFactory.getBeanProvider(RemoteMfaCredentialService.class)
        );
        emptyFactory.addBean("facade", facade);

        assertThatThrownBy(() -> facade.getStatus(0L, 1L))
                .isInstanceOf(BusinessException.class)
                .extracting(ex -> ((BusinessException) ex).getCode())
                .isEqualTo(ExtAuthMfaResultCode.MFA_EXTENSION_DISABLED.getCode());
    }
}
