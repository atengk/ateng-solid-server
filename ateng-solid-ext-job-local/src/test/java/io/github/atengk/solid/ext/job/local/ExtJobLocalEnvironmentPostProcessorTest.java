package io.github.atengk.solid.ext.job.local;

import io.github.atengk.boot.job.local.config.AtengJobLocalAutoConfiguration;
import io.github.atengk.solid.ext.job.local.env.ExtJobLocalEnvironmentPostProcessor;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.mock.env.MockEnvironment;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * {@link ExtJobLocalEnvironmentPostProcessor} 单开关防呆、默认值注入与 Redis 强依赖启动期 Fail-Fast 单元测试。
 *
 * @author Ateng
 * @since 2026-12-08
 */
class ExtJobLocalEnvironmentPostProcessorTest {

    private final ExtJobLocalEnvironmentPostProcessor postProcessor = new ExtJobLocalEnvironmentPostProcessor();
    private final SpringApplication dummyApplication = new SpringApplication();

    @Test
    @DisplayName("未显式开启 ext.job-local.enabled 时应以最高优先级强置底座调度引擎关闭")
    void shouldForceDisableBootEngineWhenExtensionDisabled() {
        MockEnvironment env = new MockEnvironment();
        env.setProperty("ateng.boot.job.local.enabled", "true");
        env.setProperty("ateng.solid.ext.job-local.enabled", "false");

        postProcessor.postProcessEnvironment(env, dummyApplication);

        assertThat(env.getProperty("ateng.boot.job.local.enabled", Boolean.class)).isFalse();
        assertThat(env.getPropertySources().contains(ExtJobLocalEnvironmentPostProcessor.OVERRIDE_PROPERTY_SOURCE_NAME))
                .isTrue();
    }

    @Test
    @DisplayName("开启 ext.job-local.enabled=true 时注入安全默认值且允许用户显式覆写")
    void shouldInjectSafeDefaultsWhenEnabledAndAllowExplicitOverride() {
        MockEnvironment env = new MockEnvironment();
        env.setProperty("ateng.solid.ext.job-local.enabled", "true");
        env.setProperty("ateng.boot.job.local.cluster-sync.type", "NONE");

        postProcessor.postProcessEnvironment(env, dummyApplication);

        assertThat(env.getProperty("ateng.boot.job.local.enabled", Boolean.class)).isTrue();
        assertThat(env.getProperty("ateng.boot.job.local.log-cleanup-interval")).isEqualTo("0s");
        assertThat(env.getProperty("ateng.boot.job.local.cluster-sync.enabled", Boolean.class)).isTrue();
        assertThat(env.getProperty("ateng.boot.job.local.cluster-sync.type")).isEqualTo("NONE");
        assertThat(env.getProperty("ateng.boot.job.local.actuator.enabled", Boolean.class)).isFalse();
        assertThat(env.getProperty("ateng.boot.job.local.persist-cluster-locked-log", Boolean.class)).isFalse();
        assertThat(env.getProperty("ateng.boot.job.local.allow-context-override-from-params", Boolean.class))
                .isFalse();
        assertThat(env.getProperty("ateng.boot.job.local.prefer-database-config", Boolean.class)).isTrue();
    }

    @Test
    @DisplayName("prod 环境显式强制 Redis 锁但缺失 Redis Bean 时触发底座启动期 Fail-Fast")
    void shouldFailFastWhenExplicitRedisClusterLockMissingRedisBean() {
        new ApplicationContextRunner()
                .withConfiguration(AutoConfigurations.of(AtengJobLocalAutoConfiguration.class))
                .withPropertyValues(
                        "spring.profiles.active=prod",
                        "ateng.boot.job.local.enabled=true",
                        "ateng.boot.job.local.cluster-lock.enabled=true",
                        "ateng.boot.job.local.cluster-lock.type=REDIS"
                )
                .run(context -> {
                    assertThat(context).hasFailed();
                    assertThat(context.getStartupFailure())
                            .hasRootCauseInstanceOf(IllegalStateException.class);
                });
    }

    @Test
    @DisplayName("prod 环境显式强制 Redis 集群同步但缺失 Redis Bean 时触发底座启动期 Fail-Fast")
    void shouldFailFastWhenExplicitRedisClusterSyncMissingRedisBean() {
        new ApplicationContextRunner()
                .withConfiguration(AutoConfigurations.of(AtengJobLocalAutoConfiguration.class))
                .withPropertyValues(
                        "spring.profiles.active=prod",
                        "ateng.boot.job.local.enabled=true",
                        "ateng.boot.job.local.cluster-sync.enabled=true",
                        "ateng.boot.job.local.cluster-sync.type=REDIS"
                )
                .run(context -> {
                    assertThat(context).hasFailed();
                    assertThat(context.getStartupFailure())
                            .hasRootCauseInstanceOf(IllegalStateException.class);
                });
    }
}
