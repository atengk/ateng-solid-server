package io.github.atengk.solid.ext.auditdiff.guard;

import io.github.atengk.solid.ext.auditdiff.properties.SolidExtAuditDiffProperties;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.support.StaticListableBeanFactory;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.mock.env.MockEnvironment;

import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;

/**
 * {@link ExtAuditDiffProdFailFastGuard} 生产环境按需 Redis Fail-Fast 守卫单元测试。
 *
 * @author Ateng
 * @since 2026-12-15
 */
class ExtAuditDiffProdFailFastGuardTest {

    @Test
    @DisplayName("非生产 Profile、关闭态或 retention-days <= 0 永久保留时允许零 Redis 正常放行")
    void shouldAllowZeroRedisInNonProdDisabledOrPermanentRetention() {
        SolidExtAuditDiffProperties disabledProps = new SolidExtAuditDiffProperties();
        disabledProps.setEnabled(false);
        MockEnvironment prodEnv = new MockEnvironment();
        prodEnv.setActiveProfiles("prod");
        assertThatCode(() -> new ExtAuditDiffProdFailFastGuard(disabledProps, prodEnv, new StaticListableBeanFactory())
                .afterSingletonsInstantiated()).doesNotThrowAnyException();

        SolidExtAuditDiffProperties devProps = new SolidExtAuditDiffProperties();
        devProps.setEnabled(true);
        devProps.setRetentionDays(180);
        MockEnvironment devEnv = new MockEnvironment();
        devEnv.setActiveProfiles("dev");
        assertThatCode(() -> new ExtAuditDiffProdFailFastGuard(devProps, devEnv, new StaticListableBeanFactory())
                .validate()).doesNotThrowAnyException();

        SolidExtAuditDiffProperties permanentProps = new SolidExtAuditDiffProperties();
        permanentProps.setEnabled(true);
        permanentProps.setRetentionDays(0);
        assertThatCode(() -> new ExtAuditDiffProdFailFastGuard(permanentProps, prodEnv, new StaticListableBeanFactory())
                .validate()).doesNotThrowAnyException();
    }

    @Test
    @DisplayName("生产环境且 retention-days > 0 时缺失 StringRedisTemplate 阻断启动，具备则通过")
    void shouldRequireRedisOnlyWhenRetentionDaysPositiveInProd() {
        SolidExtAuditDiffProperties props = new SolidExtAuditDiffProperties();
        props.setEnabled(true);
        props.setRetentionDays(180);

        MockEnvironment prodEnv = new MockEnvironment();
        prodEnv.setActiveProfiles("prod-cn");

        ExtAuditDiffProdFailFastGuard missingRedisGuard = new ExtAuditDiffProdFailFastGuard(
                props, prodEnv, new StaticListableBeanFactory());
        assertThatThrownBy(missingRedisGuard::validate)
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("StringRedisTemplate");

        StaticListableBeanFactory beanFactoryWithRedis = new StaticListableBeanFactory();
        beanFactoryWithRedis.addBean("stringRedisTemplate", mock(StringRedisTemplate.class));
        ExtAuditDiffProdFailFastGuard validGuard = new ExtAuditDiffProdFailFastGuard(
                props, prodEnv, beanFactoryWithRedis);
        assertThatCode(validGuard::validate).doesNotThrowAnyException();
    }
}
