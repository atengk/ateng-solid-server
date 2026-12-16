package io.github.atengk.solid.ext.taskcenter.controller;

import io.github.atengk.boot.core.code.CommonResultCode;
import io.github.atengk.boot.core.exception.BusinessException;
import io.github.atengk.solid.common.properties.SolidTenantProperties;
import io.github.atengk.solid.system.api.service.RemoteExtensionService;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.support.StaticListableBeanFactory;

import java.util.Collections;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

/**
 * {@link TaskWebOperatorResolver} 归属租户套餐门控单元测试。
 *
 * @author Ateng
 * @since 2026-12-16
 */
class TaskWebOperatorResolverTest {

    @Test
    @DisplayName("单租户关闭态应直接放行非平台租户且不查询 RemoteExtensionService")
    void shouldAllowNonPlatformTenantWhenTenantDisabled() {
        SolidTenantProperties tenantProperties = new SolidTenantProperties();
        tenantProperties.setEnabled(false);
        RemoteExtensionService remoteExtensionService = mock(RemoteExtensionService.class);
        TaskWebOperatorResolver resolver = buildResolver(tenantProperties, remoteExtensionService);

        assertThatCode(() -> resolver.assertOwnerTenantPackageGranted(1001L))
                .doesNotThrowAnyException();
        verifyNoInteractions(remoteExtensionService);
    }

    @Test
    @DisplayName("多租户开启态下平台租户 0 应直接放行且不查询 RemoteExtensionService")
    void shouldAllowPlatformTenantWhenTenantEnabled() {
        SolidTenantProperties tenantProperties = new SolidTenantProperties();
        tenantProperties.setEnabled(true);
        RemoteExtensionService remoteExtensionService = mock(RemoteExtensionService.class);
        TaskWebOperatorResolver resolver = buildResolver(tenantProperties, remoteExtensionService);

        assertThatCode(() -> resolver.assertOwnerTenantPackageGranted(0L))
                .doesNotThrowAnyException();
        verifyNoInteractions(remoteExtensionService);
    }

    @Test
    @DisplayName("多租户开启态下未授予 task-center 套餐的租户应抛出 403 BusinessException")
    void shouldThrowForbiddenWhenTenantPackageNotGranted() {
        SolidTenantProperties tenantProperties = new SolidTenantProperties();
        tenantProperties.setEnabled(true);
        RemoteExtensionService remoteExtensionService = mock(RemoteExtensionService.class);
        when(remoteExtensionService.resolveTenantGrantedExtensions(1001L, List.of("task-center")))
                .thenReturn(Collections.emptyList());
        TaskWebOperatorResolver resolver = buildResolver(tenantProperties, remoteExtensionService);

        assertThatThrownBy(() -> resolver.assertOwnerTenantPackageGranted(1001L))
                .isInstanceOf(BusinessException.class)
                .satisfies(ex -> assertThat(((BusinessException) ex).getCode())
                        .isEqualTo(CommonResultCode.FORBIDDEN.getCode()));
        verify(remoteExtensionService).resolveTenantGrantedExtensions(1001L, List.of("task-center"));
    }

    @Test
    @DisplayName("多租户开启态下已授予 task-center 套餐的租户应正常放行")
    void shouldAllowWhenTenantPackageGranted() {
        SolidTenantProperties tenantProperties = new SolidTenantProperties();
        tenantProperties.setEnabled(true);
        RemoteExtensionService remoteExtensionService = mock(RemoteExtensionService.class);
        when(remoteExtensionService.resolveTenantGrantedExtensions(1002L, List.of("task-center")))
                .thenReturn(List.of("task-center"));
        TaskWebOperatorResolver resolver = buildResolver(tenantProperties, remoteExtensionService);

        assertThatCode(() -> resolver.assertOwnerTenantPackageGranted(1002L))
                .doesNotThrowAnyException();
        verify(remoteExtensionService).resolveTenantGrantedExtensions(1002L, List.of("task-center"));
    }

    @Test
    @DisplayName("多租户开启态下若 RemoteExtensionService 缺失应 Fail-Closed 抛出 403 BusinessException")
    void shouldFailClosedWhenRemoteExtensionServiceMissing() {
        SolidTenantProperties tenantProperties = new SolidTenantProperties();
        tenantProperties.setEnabled(true);
        TaskWebOperatorResolver resolver = buildResolver(tenantProperties, null);

        assertThatThrownBy(() -> resolver.assertOwnerTenantPackageGranted(1003L))
                .isInstanceOf(BusinessException.class)
                .satisfies(ex -> assertThat(((BusinessException) ex).getCode())
                        .isEqualTo(CommonResultCode.FORBIDDEN.getCode()));
    }

    private static TaskWebOperatorResolver buildResolver(
            SolidTenantProperties tenantProperties,
            RemoteExtensionService remoteExtensionService
    ) {
        StaticListableBeanFactory beanFactory = new StaticListableBeanFactory();
        if (tenantProperties != null) {
            beanFactory.addBean("solidTenantProperties", tenantProperties);
        }
        if (remoteExtensionService != null) {
            beanFactory.addBean("remoteExtensionService", remoteExtensionService);
        }
        ObjectProvider<SolidTenantProperties> tenantProvider =
                beanFactory.getBeanProvider(SolidTenantProperties.class);
        ObjectProvider<RemoteExtensionService> extensionProvider =
                beanFactory.getBeanProvider(RemoteExtensionService.class);
        return new TaskWebOperatorResolver(tenantProvider, extensionProvider);
    }
}
