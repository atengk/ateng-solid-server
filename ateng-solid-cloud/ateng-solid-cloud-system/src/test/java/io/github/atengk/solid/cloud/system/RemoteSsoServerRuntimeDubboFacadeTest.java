package io.github.atengk.solid.cloud.system;

import io.github.atengk.boot.core.code.CommonResultCode;
import io.github.atengk.boot.core.exception.BusinessException;
import io.github.atengk.solid.cloud.system.facade.RemoteSsoServerRuntimeDubboFacade;
import io.github.atengk.solid.ext.sso.server.api.dto.SsoClientRuntimeDTO;
import io.github.atengk.solid.ext.sso.server.api.dto.SsoConsentRuntimeDTO;
import io.github.atengk.solid.ext.sso.server.api.dto.SsoJwkPublicDTO;
import io.github.atengk.solid.ext.sso.server.api.service.RemoteSsoServerRuntimeService;
import org.apache.dubbo.config.annotation.DubboService;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.ObjectProvider;

import java.util.List;
import java.util.Map;
import java.util.stream.Stream;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * {@link RemoteSsoServerRuntimeDubboFacade} 9 方法 1:1 透传与缺失实现 Fail-Closed 单元测试。
 *
 * @author Ateng
 * @since 2026-12-15
 */
class RemoteSsoServerRuntimeDubboFacadeTest {

    @Test
    @DisplayName("Dubbo 门面标注 @DubboService 并将全部 9 个方法 1:1 委托给底层实现")
    void shouldDelegateAllNineMethodsOneToOne() {
        assertThat(RemoteSsoServerRuntimeDubboFacade.class.isAnnotationPresent(DubboService.class)).isTrue();

        RemoteSsoServerRuntimeService delegate = mock(RemoteSsoServerRuntimeService.class);
        SsoClientRuntimeDTO client = SsoClientRuntimeDTO.builder().clientId("ssocli_app").build();
        SsoJwkPublicDTO jwk = SsoJwkPublicDTO.builder().kid("kid-1").build();
        SsoConsentRuntimeDTO consent = SsoConsentRuntimeDTO.builder().clientId("ssocli_app").build();

        when(delegate.getClientByClientId("ssocli_app")).thenReturn(client);
        when(delegate.verifyClientSecret("ssocli_app", "sec")).thenReturn(true);
        when(delegate.listAllEnabledAllowedOrigins()).thenReturn(List.of("https://app.example.com"));
        when(delegate.listVerificationPublicJwks()).thenReturn(List.of(jwk));
        when(delegate.getActiveKeyId()).thenReturn("kid-1");
        when(delegate.signIdTokenJws(Map.of("typ", "JWT"), Map.of("sub", "1"))).thenReturn("a.b.c");
        when(delegate.findConsent(0L, 1L, "ssocli_app")).thenReturn(consent);

        RemoteSsoServerRuntimeDubboFacade facade = new RemoteSsoServerRuntimeDubboFacade(providerOf(delegate));

        assertThat(facade.getClientByClientId("ssocli_app")).isSameAs(client);
        assertThat(facade.verifyClientSecret("ssocli_app", "sec")).isTrue();
        assertThat(facade.listAllEnabledAllowedOrigins()).containsExactly("https://app.example.com");
        assertThat(facade.listVerificationPublicJwks()).containsExactly(jwk);
        assertThat(facade.getActiveKeyId()).isEqualTo("kid-1");
        assertThat(facade.signIdTokenJws(Map.of("typ", "JWT"), Map.of("sub", "1"))).isEqualTo("a.b.c");
        assertThat(facade.findConsent(0L, 1L, "ssocli_app")).isSameAs(consent);

        facade.saveMergedConsent(0L, 1L, "ssocli_app", List.of("openid"));
        verify(delegate).saveMergedConsent(0L, 1L, "ssocli_app", List.of("openid"));

        facade.revokeConsent(0L, 1L, "ssocli_app");
        verify(delegate).revokeConsent(0L, 1L, "ssocli_app");
    }

    @Test
    @DisplayName("扩展未启用导致底层实现缺失时 Fail-Closed 抛出 SERVICE_UNAVAILABLE")
    void shouldFailClosedWhenDelegateMissing() {
        RemoteSsoServerRuntimeDubboFacade facade = new RemoteSsoServerRuntimeDubboFacade(providerOf());

        assertThatThrownBy(() -> facade.getClientByClientId("ssocli_app"))
                .isInstanceOf(BusinessException.class)
                .satisfies(ex -> assertThat(((BusinessException) ex).getCode())
                        .isEqualTo(CommonResultCode.SERVICE_UNAVAILABLE.getCode()));
    }

    @SuppressWarnings("unchecked")
    private static ObjectProvider<RemoteSsoServerRuntimeService> providerOf(RemoteSsoServerRuntimeService... beans) {
        ObjectProvider<RemoteSsoServerRuntimeService> provider = mock(ObjectProvider.class);
        when(provider.orderedStream()).thenAnswer(inv -> Stream.of(beans));
        return provider;
    }
}
