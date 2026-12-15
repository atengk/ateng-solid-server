package io.github.atengk.solid.cloud.auth;

import io.github.atengk.solid.cloud.auth.config.ExtSsoServerDubboReferenceConfiguration;
import io.github.atengk.solid.ext.sso.server.api.service.RemoteSsoServerRuntimeService;
import org.apache.dubbo.config.annotation.DubboReference;
import org.apache.dubbo.config.spring.ReferenceBean;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.boot.env.YamlPropertySourceLoader;
import org.springframework.context.annotation.Bean;
import org.springframework.core.env.PropertySource;
import org.springframework.core.io.ClassPathResource;
import org.springframework.core.io.FileSystemResource;

import java.io.IOException;
import java.lang.reflect.Method;
import java.lang.reflect.ParameterizedType;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * {@code ateng-solid-cloud-auth} 对 {@code ext-sso-server} 的 Dubbo 消费端契约与配置围栏测试。
 *
 * @author Ateng
 * @since 2026-12-15
 */
class CloudAuthExtSsoServerIntegrationTest {

    @Test
    @DisplayName("ExtSsoServerDubboReferenceConfiguration 严守零字段注入且配置 3s/零重试 ReferenceBean")
    void shouldEnforceDubboReferenceContractWithoutFieldInjection() throws NoSuchMethodException {
        Class<ExtSsoServerDubboReferenceConfiguration> cfgClass = ExtSsoServerDubboReferenceConfiguration.class;
        assertThat(cfgClass.getDeclaredFields()).isEmpty();

        Method method = cfgClass.getDeclaredMethod("remoteSsoServerRuntimeServiceReferenceBean");
        assertThat(method.getReturnType()).isEqualTo(ReferenceBean.class);
        assertThat(method.getGenericReturnType()).isInstanceOf(ParameterizedType.class);
        ParameterizedType genericType = (ParameterizedType) method.getGenericReturnType();
        assertThat(genericType.getActualTypeArguments()).containsExactly(RemoteSsoServerRuntimeService.class);

        assertThat(method.isAnnotationPresent(Bean.class)).isTrue();
        DubboReference reference = method.getAnnotation(DubboReference.class);
        assertThat(reference).isNotNull();
        assertThat(reference.check()).isFalse();
        assertThat(reference.timeout()).isEqualTo(3000);
        assertThat(reference.retries()).isZero();
    }

    @Test
    @DisplayName("cloud-auth 本地与 Nacos 模板均完整声明 EXT:SSO_SERVER_CFG 围栏且默认关闭")
    void shouldDeclareSsoServerConfigFenceDisabledByDefault() throws IOException {
        YamlPropertySourceLoader loader = new YamlPropertySourceLoader();
        Path serverRoot = locateServerRoot();

        PropertySource<?> authBase = loadYaml(loader, "auth-base", new ClassPathResource("application.yml"));
        PropertySource<?> nacosAuth = loadYaml(
                loader,
                "nacos-auth",
                new FileSystemResource(serverRoot.resolve("deploy/nacos/ateng-solid-cloud-auth.yaml"))
        );

        for (PropertySource<?> ps : List.of(authBase, nacosAuth)) {
            assertThat(ps.getProperty("ateng.solid.ext.sso-server.enabled"))
                    .isEqualTo("${SOLID_EXT_SSO_SERVER_ENABLED:false}");
            assertThat(ps.getProperty("ateng.solid.ext.sso-server.issuer"))
                    .isEqualTo("${SOLID_EXT_SSO_SERVER_ISSUER:}");
            assertThat(ps.getProperty("ateng.solid.ext.sso-server.admin-frontend-origin"))
                    .isEqualTo("${SOLID_EXT_SSO_SERVER_ADMIN_ORIGIN:http://localhost:28000}");
            assertThat(ps.getProperty("ateng.solid.ext.sso-server.allow-insecure-http-redirect"))
                    .isEqualTo("${SOLID_EXT_SSO_SERVER_ALLOW_INSECURE_HTTP:false}");
        }
    }

    private static PropertySource<?> loadYaml(
            YamlPropertySourceLoader loader,
            String name,
            org.springframework.core.io.Resource resource
    ) throws IOException {
        List<PropertySource<?>> sources = loader.load(name, resource);
        assertThat(sources).hasSize(1);
        return sources.getFirst();
    }

    private static Path locateServerRoot() {
        Path current = Path.of("").toAbsolutePath().normalize();
        for (int i = 0; i < 6 && current != null; i++) {
            if (Files.isRegularFile(current.resolve("pom.xml"))
                    && Files.isRegularFile(current.resolve("ateng-solid-cloud/pom.xml"))) {
                return current;
            }
            if (Files.isRegularFile(current.resolve("ateng-solid-server/pom.xml"))
                    && Files.isRegularFile(current.resolve("ateng-solid-server/ateng-solid-cloud/pom.xml"))) {
                return current.resolve("ateng-solid-server");
            }
            current = current.getParent();
        }
        throw new IllegalStateException("无法定位 ateng-solid-server 仓库根目录");
    }
}
