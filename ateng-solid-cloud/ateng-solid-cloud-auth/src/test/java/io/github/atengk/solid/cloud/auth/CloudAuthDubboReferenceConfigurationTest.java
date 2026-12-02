package io.github.atengk.solid.cloud.auth;

import io.github.atengk.boot.core.exception.BusinessException;
import io.github.atengk.boot.satoken.autoconfigure.AtengSaTokenAutoConfiguration;
import io.github.atengk.boot.satoken.cache.UserRolePermissionLoader;
import io.github.atengk.boot.satoken.spi.TenantHeaderSwitchValidator;
import io.github.atengk.boot.web.audit.OperateLogStorageProvider;
import io.github.atengk.cloud.dubbo.filter.DubboConsumerExceptionClusterFilter;
import io.github.atengk.cloud.dubbo.properties.AtengDubboProperties;
import io.github.atengk.cloud.dubbo.support.DubboPropertiesHolder;
import io.github.atengk.solid.cloud.auth.config.CloudAuthDubboReferenceConfiguration;
import io.github.atengk.solid.security.SolidOperateLogStorageProvider;
import io.github.atengk.solid.security.SolidSecurityAutoConfiguration;
import io.github.atengk.solid.security.SolidUserRolePermissionLoader;
import io.github.atengk.solid.security.TenantHeaderSwitchValidatorImpl;
import io.github.atengk.solid.system.api.service.RemoteAuditLogService;
import io.github.atengk.solid.system.api.service.RemoteExtensionService;
import io.github.atengk.solid.system.api.service.RemotePermissionService;
import io.github.atengk.solid.system.api.service.RemoteTenantService;
import io.github.atengk.solid.system.api.service.RemoteUserService;
import org.apache.dubbo.common.URL;
import org.apache.dubbo.config.annotation.DubboReference;
import org.apache.dubbo.config.spring.ReferenceBean;
import org.apache.dubbo.rpc.Invocation;
import org.apache.dubbo.rpc.Invoker;
import org.apache.dubbo.rpc.RpcException;
import org.apache.dubbo.spring.boot.autoconfigure.DubboAutoConfiguration;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.context.annotation.Bean;

import java.lang.reflect.Method;
import java.lang.reflect.ParameterizedType;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * {@link CloudAuthDubboReferenceConfiguration} 与消费端 RPC 异常转译过滤器单元测试，
 * 验证零字段注入 {@code @Bean + @DubboReference} 工厂方法契约、条件关闭开关及消费端 {@link RpcException} 因果转译行为。
 *
 * @author Ateng
 * @since 2026-11-29
 */
class CloudAuthDubboReferenceConfigurationTest {

    private static final Map<String, Class<?>> EXPECTED_REFERENCE_METHODS = Map.of(
            "remoteUserServiceReferenceBean", RemoteUserService.class,
            "remoteTenantServiceReferenceBean", RemoteTenantService.class,
            "remotePermissionServiceReferenceBean", RemotePermissionService.class,
            "remoteAuditLogServiceReferenceBean", RemoteAuditLogService.class,
            "remoteExtensionServiceReferenceBean", RemoteExtensionService.class
    );

    @Test
    @DisplayName("应当通过 5 个无字段注入 @Bean+@DubboReference 工厂方法暴露 ReferenceBean，且审计与扩展方法声明短超时 zero-retry")
    void shouldDeclareFiveReferenceBeanFactoriesWithoutHardcodedGroupOrVersion() throws NoSuchMethodException {
        Class<CloudAuthDubboReferenceConfiguration> configClass = CloudAuthDubboReferenceConfiguration.class;
        assertThat(configClass.getDeclaredFields()).isEmpty();

        for (Map.Entry<String, Class<?>> entry : EXPECTED_REFERENCE_METHODS.entrySet()) {
            Method method = configClass.getDeclaredMethod(entry.getKey());
            assertThat(method.getReturnType()).isEqualTo(ReferenceBean.class);
            assertThat(method.getGenericReturnType()).isInstanceOf(ParameterizedType.class);
            ParameterizedType genericType = (ParameterizedType) method.getGenericReturnType();
            assertThat(genericType.getActualTypeArguments()).containsExactly(entry.getValue());

            assertThat(method.isAnnotationPresent(Bean.class)).isTrue();
            DubboReference reference = method.getAnnotation(DubboReference.class);
            assertThat(reference).isNotNull();
            assertThat(reference.check()).isFalse();
            assertThat(reference.group()).isEmpty();
            assertThat(reference.version()).isEmpty();

            if ("remoteAuditLogServiceReferenceBean".equals(entry.getKey())
                    || "remoteExtensionServiceReferenceBean".equals(entry.getKey())) {
                assertThat(reference.timeout()).isEqualTo(3000);
                assertThat(reference.retries()).isZero();
            }
        }
    }

    @Test
    @DisplayName("默认应借助 DubboAutoConfiguration 自动绑定 5 个 ReferenceBean；consumer-enabled=false 时完全跳过")
    void shouldRegisterByDefaultAndBackOffWhenConsumerDisabled() {
        ApplicationContextRunner baseRunner = new ApplicationContextRunner()
                .withConfiguration(AutoConfigurations.of(
                        DubboAutoConfiguration.class,
                        SolidSecurityAutoConfiguration.class,
                        AtengSaTokenAutoConfiguration.class
                ))
                .withUserConfiguration(CloudAuthDubboReferenceConfiguration.class)
                .withPropertyValues(
                        "dubbo.application.name=ateng-solid-cloud-auth-unit",
                        "dubbo.application.qos-enable=false",
                        "dubbo.registry.address=N/A",
                        "dubbo.consumer.url=tri://127.0.0.1:30102",
                        "dubbo.consumer.init=false",
                        "dubbo.consumer.check=false",
                        "ateng.boot.redis.enabled=false"
                );

        baseRunner.run(context -> {
            assertThat(context).hasSingleBean(CloudAuthDubboReferenceConfiguration.class);
            assertThat(context.getBeanNamesForType(ReferenceBean.class)).hasSize(5);
            assertThat(context).hasSingleBean(RemoteUserService.class);
            assertThat(context).hasSingleBean(RemoteTenantService.class);
            assertThat(context).hasSingleBean(RemotePermissionService.class);
            assertThat(context).hasSingleBean(RemoteAuditLogService.class);
            assertThat(context).hasSingleBean(RemoteExtensionService.class);
            assertThat(context.getBean(UserRolePermissionLoader.class))
                    .isInstanceOf(SolidUserRolePermissionLoader.class);
            assertThat(context.getBean(TenantHeaderSwitchValidator.class))
                    .isInstanceOf(TenantHeaderSwitchValidatorImpl.class);
            assertThat(context.getBean(OperateLogStorageProvider.class))
                    .isInstanceOf(SolidOperateLogStorageProvider.class);
        });

        baseRunner.withPropertyValues("ateng.solid.cloud.dubbo.consumer-enabled=false")
                .run(context -> {
                    assertThat(context).doesNotHaveBean(CloudAuthDubboReferenceConfiguration.class);
                    assertThat(context.getBeanNamesForType(ReferenceBean.class)).isEmpty();
                });
    }

    @Test
    @DisplayName("开启 translate-consumer-rpc-exception 后消费端 RpcException 超时应当被转译为受管 BusinessException")
    void shouldTranslateConsumerRpcExceptionToBusinessExceptionWhenEnabled() {
        AtengDubboProperties properties = new AtengDubboProperties();
        properties.setEnabled(true);
        properties.getException().setEnabled(true);
        properties.getException().setTranslateConsumerRpcException(true);

        DubboPropertiesHolder.set(properties);
        try {
            DubboConsumerExceptionClusterFilter filter = new DubboConsumerExceptionClusterFilter();
            @SuppressWarnings("unchecked")
            Invoker<RemoteUserService> invoker = mock(Invoker.class);
            when(invoker.getInterface()).thenReturn(RemoteUserService.class);
            when(invoker.getUrl()).thenReturn(
                    URL.valueOf("tri://127.0.0.1:30102/io.github.atengk.solid.system.api.service.RemoteUserService?side=consumer")
            );
            Invocation invocation = mock(Invocation.class);
            when(invocation.getMethodName()).thenReturn("getAuthUserByUsername");
            when(invocation.getServiceName()).thenReturn(RemoteUserService.class.getName());
            when(invocation.getParameterTypes()).thenReturn(new Class<?>[]{Long.class, String.class});
            when(invocation.getArguments()).thenReturn(new Object[]{0L, "superadmin"});
            when(invoker.invoke(invocation))
                    .thenThrow(new RpcException(RpcException.TIMEOUT_EXCEPTION, "simulated remote timeout"));

            assertThatThrownBy(() -> filter.invoke(invoker, invocation))
                    .isInstanceOf(BusinessException.class);
        } finally {
            DubboPropertiesHolder.reset();
        }
    }
}
