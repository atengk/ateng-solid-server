package io.github.atengk.solid.ext.i18n.runtime.guard;

import io.github.atengk.boot.i18n.properties.I18nProperties;
import io.github.atengk.solid.ext.i18n.runtime.properties.SolidExtI18nProperties;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.support.StaticListableBeanFactory;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.mock.env.MockEnvironment;

import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;

/**
 * {@link ExtI18nProdFailFastGuard} 生产环境 Cloud 态 Fail-Fast 与单体态平滑降级单元测试。
 *
 * @author Ateng
 * @since 2026-12-17
 */
class ExtI18nProdFailFastGuardTest {

    @Test
    @DisplayName("关闭态或非生产 Profile 应直接放行")
    void shouldBypassWhenDisabledOrNonProd() {
        SolidExtI18nProperties disabled = new SolidExtI18nProperties();
        MockEnvironment prodEnv = new MockEnvironment().withProperty("spring.cloud.nacos.discovery.enabled", "true");
        prodEnv.setActiveProfiles("prod");
        ExtI18nProdFailFastGuard disabledGuard = new ExtI18nProdFailFastGuard(
                disabled, new StaticListableBeanFactory().getBeanProvider(I18nProperties.class), prodEnv, new StaticListableBeanFactory()
        );
        assertThatCode(disabledGuard::validate).doesNotThrowAnyException();

        SolidExtI18nProperties enabled = new SolidExtI18nProperties();
        enabled.setEnabled(true);
        MockEnvironment devEnv = new MockEnvironment().withProperty("spring.cloud.nacos.discovery.enabled", "true");
        devEnv.setActiveProfiles("dev");
        ExtI18nProdFailFastGuard devGuard = new ExtI18nProdFailFastGuard(
                enabled, new StaticListableBeanFactory().getBeanProvider(I18nProperties.class), devEnv, new StaticListableBeanFactory()
        );
        assertThatCode(devGuard::validate).doesNotThrowAnyException();
    }

    @Test
    @DisplayName("prod Cloud 分布式态缺少 Redis 或关闭 L2/广播/底座开关时必须抛出 IllegalStateException")
    void shouldFailFastInProdCloudModeWhenRedisOrClusterMissing() {
        SolidExtI18nProperties enabled = new SolidExtI18nProperties();
        enabled.setEnabled(true);

        MockEnvironment cloudEnv = new MockEnvironment()
                .withProperty("spring.cloud.nacos.discovery.enabled", "true");
        cloudEnv.setActiveProfiles("prod");

        I18nProperties healthyBootProps = new I18nProperties();
        healthyBootProps.setEnabled(true);
        healthyBootProps.getCache().setRedisEnabled(true);
        healthyBootProps.getCluster().setEnabled(true);

        // 1. 缺 StringRedisTemplate Bean
        StaticListableBeanFactory noRedisFactory = new StaticListableBeanFactory();
        noRedisFactory.addBean("i18nProperties", healthyBootProps);
        assertThatThrownBy(() -> new ExtI18nProdFailFastGuard(
                enabled, noRedisFactory.getBeanProvider(I18nProperties.class), cloudEnv, noRedisFactory
        ).validate())
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("StringRedisTemplate");

        // 2. redis-enabled=false
        I18nProperties noL2Props = new I18nProperties();
        noL2Props.setEnabled(true);
        noL2Props.getCache().setRedisEnabled(false);
        noL2Props.getCluster().setEnabled(true);
        StaticListableBeanFactory noL2Factory = factoryWithRedis(noL2Props);
        assertThatThrownBy(() -> new ExtI18nProdFailFastGuard(
                enabled, noL2Factory.getBeanProvider(I18nProperties.class), cloudEnv, noL2Factory
        ).validate())
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("redis-enabled=false");

        // 3. cluster.enabled=false
        I18nProperties noClusterProps = new I18nProperties();
        noClusterProps.setEnabled(true);
        noClusterProps.getCache().setRedisEnabled(true);
        noClusterProps.getCluster().setEnabled(false);
        StaticListableBeanFactory noClusterFactory = factoryWithRedis(noClusterProps);
        assertThatThrownBy(() -> new ExtI18nProdFailFastGuard(
                enabled, noClusterFactory.getBeanProvider(I18nProperties.class), cloudEnv, noClusterFactory
        ).validate())
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("cluster.enabled=false");

        // 4. boot.enabled=false
        I18nProperties bootOffProps = new I18nProperties();
        bootOffProps.setEnabled(false);
        StaticListableBeanFactory bootOffFactory = factoryWithRedis(bootOffProps);
        assertThatThrownBy(() -> new ExtI18nProdFailFastGuard(
                enabled, bootOffFactory.getBeanProvider(I18nProperties.class), cloudEnv, bootOffFactory
        ).validate())
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("ateng.boot.i18n.enabled=false");

        // 5. 全部就绪时放行
        StaticListableBeanFactory healthyFactory = factoryWithRedis(healthyBootProps);
        assertThatCode(() -> new ExtI18nProdFailFastGuard(
                enabled, healthyFactory.getBeanProvider(I18nProperties.class), cloudEnv, healthyFactory
        ).validate()).doesNotThrowAnyException();
    }

    @Test
    @DisplayName("prod 单体态无 Redis 或关闭 L2/广播时应平滑降级放行不阻断启动")
    void shouldWarnAndPassInProdMonolithMode() {
        SolidExtI18nProperties enabled = new SolidExtI18nProperties();
        enabled.setEnabled(true);

        MockEnvironment monolithEnv = new MockEnvironment();
        monolithEnv.setActiveProfiles("prod");

        I18nProperties degradedProps = new I18nProperties();
        degradedProps.setEnabled(true);
        degradedProps.getCache().setRedisEnabled(false);
        degradedProps.getCluster().setEnabled(false);

        StaticListableBeanFactory factory = new StaticListableBeanFactory();
        factory.addBean("i18nProperties", degradedProps);

        assertThatCode(() -> new ExtI18nProdFailFastGuard(
                enabled, factory.getBeanProvider(I18nProperties.class), monolithEnv, factory
        ).validate()).doesNotThrowAnyException();
    }

    private static StaticListableBeanFactory factoryWithRedis(I18nProperties bootProps) {
        StaticListableBeanFactory factory = new StaticListableBeanFactory();
        factory.addBean("i18nProperties", bootProps);
        factory.addBean("stringRedisTemplate", mock(StringRedisTemplate.class));
        return factory;
    }
}
