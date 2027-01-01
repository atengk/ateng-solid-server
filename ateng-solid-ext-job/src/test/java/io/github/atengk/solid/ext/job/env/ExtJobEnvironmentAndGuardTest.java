package io.github.atengk.solid.ext.job.env;

import io.github.atengk.job.transport.http.protocol.WorkerAuthMode;
import io.github.atengk.solid.ext.job.controller.ExtJobConsoleProxyController;
import io.github.atengk.solid.ext.job.enums.ExtJobMode;
import io.github.atengk.solid.ext.job.guard.ExtJobProdFailFastGuard;
import io.github.atengk.solid.ext.job.properties.SolidExtJobProperties;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.support.DefaultListableBeanFactory;
import org.springframework.core.env.MapPropertySource;
import org.springframework.mock.env.MockEnvironment;

import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * {@link ExtJobEnvironmentPostProcessor} 单开关退让/安全硬锁与 {@link ExtJobProdFailFastGuard}
 * 生产环境四重启动守卫单元测试。
 *
 * @author Ateng
 * @since 2027-01-01
 */
class ExtJobEnvironmentAndGuardTest {

    @Test
    @DisplayName("未启用 ext-job 时应当最高优先级压低 ateng.job.enabled=false，阻断底层默认激活")
    void shouldSuppressWorkerStarterWhenExtJobDisabled() {
        MockEnvironment env = new MockEnvironment();
        env.getPropertySources().addFirst(new MapPropertySource("custom", Map.of(
                "ateng.job.enabled", "true"
        )));

        new ExtJobEnvironmentPostProcessor().postProcessEnvironment(env, null);

        assertThat(env.getProperty("ateng.job.enabled", Boolean.class)).isFalse();
    }

    @Test
    @DisplayName("启用 ext-job 且默认内嵌模式时应当锁定 ateng.job.mode=embedded、关闭 HttpJob 并桥接同源控制台路径")
    void shouldLockEmbeddedModeAndBridgeConsolePathByDefault() {
        MockEnvironment env = new MockEnvironment();
        env.setProperty("ateng.solid.ext.job.enabled", "true");
        env.setProperty("ateng.solid.ext.job.worker-group", "solid-erp");
        env.setProperty("ateng.job.http-job.enabled", "true");

        new ExtJobEnvironmentPostProcessor().postProcessEnvironment(env, null);

        assertThat(env.getProperty("ateng.job.enabled", Boolean.class)).isTrue();
        assertThat(env.getProperty("ateng.job.mode")).isEqualTo("embedded");
        assertThat(env.getProperty("ateng.job.http-job.enabled", Boolean.class)).isFalse();
        assertThat(env.getProperty("ateng.job.virtual-threads", Boolean.class)).isTrue();
        assertThat(env.getProperty("ateng.job.worker-group")).isEqualTo("solid-erp");
        assertThat(env.getProperty("ateng.job.scheduler.enabled", Boolean.class)).isTrue();
        assertThat(env.getProperty("ateng.job.console.enabled", Boolean.class)).isTrue();
        assertThat(env.getProperty("ateng.job.console.base-path")).isEqualTo(ExtJobConsoleProxyController.MOUNT_PREFIX);
        assertThat(env.getProperty("ateng.job.console.tenant-header")).isEqualTo("X-Ateng-Job-Tenant");
        assertThat(env.getProperty("ateng.job.schema.auto-migrate", Boolean.class)).isTrue();
        assertThat(env.getProperty("ateng.solid.ext.job.demo-tenant-id")).isEqualTo("default");

        MockEnvironment multiTenantEnv = new MockEnvironment();
        multiTenantEnv.setProperty("ateng.solid.ext.job.enabled", "true");
        multiTenantEnv.setProperty("ateng.solid.tenant.enabled", "true");
        new ExtJobEnvironmentPostProcessor().postProcessEnvironment(multiTenantEnv, null);
        assertThat(multiTenantEnv.getProperty("ateng.solid.ext.job.demo-tenant-id")).isEqualTo("0");
    }

    @Test
    @DisplayName("启用 ext-job 且切换 remote 模式时应当锁定 ateng.job.mode=remote、关闭 HttpJob 并桥接外置地址与鉴权默认值")
    void shouldLockHttpJobOffAndBridgePropertiesWhenEnabled() {
        MockEnvironment env = new MockEnvironment();
        env.setProperty("ateng.solid.ext.job.enabled", "true");
        env.setProperty("ateng.solid.ext.job.mode", "remote");
        env.setProperty("ateng.solid.ext.job.server-urls", "http://127.0.0.1:28900,http://127.0.0.1:28901");
        env.setProperty("ateng.solid.ext.job.worker-group", "solid-erp");
        env.setProperty("ateng.solid.ext.job.worker-auth-mode", "HMAC_SHA256");
        env.setProperty("ateng.solid.ext.job.worker-hmac-secret", "solid-hmac-secret-123456");
        env.setProperty("ateng.job.http-job.enabled", "true");

        new ExtJobEnvironmentPostProcessor().postProcessEnvironment(env, null);

        assertThat(env.getProperty("ateng.job.enabled", Boolean.class)).isTrue();
        assertThat(env.getProperty("ateng.job.mode")).isEqualTo("remote");
        assertThat(env.getProperty("ateng.job.http-job.enabled", Boolean.class)).isFalse();
        assertThat(env.getProperty("ateng.job.virtual-threads", Boolean.class)).isTrue();
        assertThat(env.getProperty("ateng.job.worker-group")).isEqualTo("solid-erp");
        assertThat(env.getProperty("ateng.job.remote.server-urls"))
                .isEqualTo("http://127.0.0.1:28900,http://127.0.0.1:28901");
        assertThat(env.getProperty("ateng.job.remote.auth.mode")).isEqualTo("HMAC_SHA256");
        assertThat(env.getProperty("ateng.job.remote.auth.hmac.secret")).isEqualTo("solid-hmac-secret-123456");
    }

    @Test
    @DisplayName("生产 Profile 内嵌模式启用 ext-job 仅需阻断演示处理器，不强制外置地址与远程密钥")
    void shouldAllowEmbeddedProdWithoutRemoteSecretsButBlockDemoHandlers() {
        MockEnvironment prodEnv = new MockEnvironment();
        prodEnv.setActiveProfiles("prod");
        DefaultListableBeanFactory beanFactory = new DefaultListableBeanFactory();

        SolidExtJobProperties embeddedProd = new SolidExtJobProperties();
        embeddedProd.setEnabled(true);
        embeddedProd.setMode(ExtJobMode.EMBEDDED);
        embeddedProd.setDemoHandlersEnabled(false);
        assertThatCode(() -> new ExtJobProdFailFastGuard(
                embeddedProd, prodEnv, beanFactory.getBeanProvider(io.github.atengk.job.worker.spring.autoconfigure.AtengJobWorkerProperties.class)
        ).validate()).doesNotThrowAnyException();

        embeddedProd.setDemoHandlersEnabled(true);
        assertThatThrownBy(() -> new ExtJobProdFailFastGuard(
                embeddedProd, prodEnv, beanFactory.getBeanProvider(io.github.atengk.job.worker.spring.autoconfigure.AtengJobWorkerProperties.class)
        ).validate()).isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("demo-handlers-enabled");
    }

    @Test
    @DisplayName("生产 Profile 启用 ext-job 时应当严格执行四重 Fail-Fast 安全守卫")
    void shouldEnforceFourFailFastGuardsInProdProfile() {
        MockEnvironment prodEnv = new MockEnvironment();
        prodEnv.setActiveProfiles("prod");
        DefaultListableBeanFactory beanFactory = new DefaultListableBeanFactory();

        // 1. 合法生产配置放行
        SolidExtJobProperties valid = buildValidProdProps();
        assertThatCode(() -> new ExtJobProdFailFastGuard(
                valid, prodEnv, beanFactory.getBeanProvider(io.github.atengk.job.worker.spring.autoconfigure.AtengJobWorkerProperties.class)
        ).validate()).doesNotThrowAnyException();

        // 2. 开启演示处理器拦截
        SolidExtJobProperties withDemo = buildValidProdProps();
        withDemo.setDemoHandlersEnabled(true);
        assertThatThrownBy(() -> new ExtJobProdFailFastGuard(
                withDemo, prodEnv, beanFactory.getBeanProvider(io.github.atengk.job.worker.spring.autoconfigure.AtengJobWorkerProperties.class)
        ).validate()).isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("demo-handlers-enabled");

        // 3. 空 server-urls 拦截
        SolidExtJobProperties noUrl = buildValidProdProps();
        noUrl.setServerUrls(List.of());
        assertThatThrownBy(() -> new ExtJobProdFailFastGuard(
                noUrl, prodEnv, beanFactory.getBeanProvider(io.github.atengk.job.worker.spring.autoconfigure.AtengJobWorkerProperties.class)
        ).validate()).isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("server-urls");

        // 4. NONE 机器鉴权拦截
        SolidExtJobProperties noneAuth = buildValidProdProps();
        noneAuth.setWorkerAuthMode(WorkerAuthMode.NONE);
        assertThatThrownBy(() -> new ExtJobProdFailFastGuard(
                noneAuth, prodEnv, beanFactory.getBeanProvider(io.github.atengk.job.worker.spring.autoconfigure.AtengJobWorkerProperties.class)
        ).validate()).isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("NONE");

        // 5. 过短 HMAC 密钥拦截
        SolidExtJobProperties shortHmac = buildValidProdProps();
        shortHmac.setWorkerHmacSecret("short-key");
        assertThatThrownBy(() -> new ExtJobProdFailFastGuard(
                shortHmac, prodEnv, beanFactory.getBeanProvider(io.github.atengk.job.worker.spring.autoconfigure.AtengJobWorkerProperties.class)
        ).validate()).isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("16");

        // 6. 过短代理共享密钥拦截
        SolidExtJobProperties shortProxySecret = buildValidProdProps();
        shortProxySecret.getConsole().setProxySharedSecret("too-short");
        assertThatThrownBy(() -> new ExtJobProdFailFastGuard(
                shortProxySecret, prodEnv, beanFactory.getBeanProvider(io.github.atengk.job.worker.spring.autoconfigure.AtengJobWorkerProperties.class)
        ).validate()).isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("proxy-shared-secret");

        // 7. 非 prod Profile 放行（便于本地 dev 调试）
        MockEnvironment devEnv = new MockEnvironment();
        devEnv.setActiveProfiles("dev");
        assertThatCode(() -> new ExtJobProdFailFastGuard(
                shortProxySecret, devEnv, beanFactory.getBeanProvider(io.github.atengk.job.worker.spring.autoconfigure.AtengJobWorkerProperties.class)
        ).validate()).doesNotThrowAnyException();
    }

    @Test
    @DisplayName("SolidExtJobProperties.toString 必须严格脱敏，绝不回显机器密钥与代理共享密钥")
    void shouldRedactSecretsInToString() {
        SolidExtJobProperties props = buildValidProdProps();
        props.setWorkerStaticToken("top-secret-static-token-value");

        String text = props.toString();
        assertThat(text)
                .doesNotContain("prod-worker-hmac-secret-0123456789")
                .doesNotContain("prod-proxy-shared-secret-0123456789")
                .doesNotContain("top-secret-static-token-value");
    }

    private static SolidExtJobProperties buildValidProdProps() {
        SolidExtJobProperties props = new SolidExtJobProperties();
        props.setEnabled(true);
        props.setMode(ExtJobMode.REMOTE);
        props.setServerUrls(List.of("https://job.internal.example.com"));
        props.setWorkerGroup("solid-server");
        props.setWorkerAuthMode(WorkerAuthMode.HMAC_SHA256);
        props.setWorkerHmacSecret("prod-worker-hmac-secret-0123456789");
        props.setDemoHandlersEnabled(false);
        props.getConsole().setProxySharedSecret("prod-proxy-shared-secret-0123456789");
        return props;
    }
}
