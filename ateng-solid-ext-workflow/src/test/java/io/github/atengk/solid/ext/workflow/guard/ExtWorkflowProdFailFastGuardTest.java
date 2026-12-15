package io.github.atengk.solid.ext.workflow.guard;

import io.github.atengk.boot.workflow.enums.WorkflowStorageMode;
import io.github.atengk.boot.workflow.properties.WorkflowProperties;
import io.github.atengk.solid.ext.workflow.api.properties.SolidExtWorkflowProperties;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.support.StaticListableBeanFactory;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.mock.env.MockEnvironment;

import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;

/**
 * {@link ExtWorkflowProdFailFastGuard} 生产环境 Fail-Fast 防呆守卫单元测试。
 *
 * @author Ateng
 * @since 2026-12-15
 */
class ExtWorkflowProdFailFastGuardTest {

    @Test
    @DisplayName("扩展关闭或非生产环境时应当平滑放行")
    void shouldPassWhenDisabledOrNonProd() {
        SolidExtWorkflowProperties disabledProps = new SolidExtWorkflowProperties();
        disabledProps.setEnabled(false);

        MockEnvironment prodEnv = new MockEnvironment();
        prodEnv.setActiveProfiles("prod");
        StaticListableBeanFactory emptyBeans = new StaticListableBeanFactory();

        ExtWorkflowProdFailFastGuard disabledGuard = new ExtWorkflowProdFailFastGuard(
                disabledProps, prodEnv, emptyBeans, emptyBeans.getBeanProvider(WorkflowProperties.class));
        assertThatCode(disabledGuard::validate).doesNotThrowAnyException();

        SolidExtWorkflowProperties enabledProps = new SolidExtWorkflowProperties();
        enabledProps.setEnabled(true);
        MockEnvironment devEnv = new MockEnvironment();
        devEnv.setActiveProfiles("dev");

        ExtWorkflowProdFailFastGuard devGuard = new ExtWorkflowProdFailFastGuard(
                enabledProps, devEnv, emptyBeans, emptyBeans.getBeanProvider(WorkflowProperties.class));
        assertThatCode(devGuard::validate).doesNotThrowAnyException();
    }

    @Test
    @DisplayName("生产环境启用工作流缺少 StringRedisTemplate 时应阻断启动并抛出 120021")
    void shouldFailFastInProdWhenRedisMissing() {
        SolidExtWorkflowProperties props = new SolidExtWorkflowProperties();
        props.setEnabled(true);

        MockEnvironment prodEnv = new MockEnvironment();
        prodEnv.setActiveProfiles("prod-cn");
        StaticListableBeanFactory beanFactory = new StaticListableBeanFactory();
        WorkflowProperties wfProps = new WorkflowProperties();
        wfProps.setStorageMode(WorkflowStorageMode.MYBATIS_PLUS);
        beanFactory.addBean("workflowProperties", wfProps);

        ExtWorkflowProdFailFastGuard guard = new ExtWorkflowProdFailFastGuard(
                props, prodEnv, beanFactory, beanFactory.getBeanProvider(WorkflowProperties.class));

        assertThatThrownBy(guard::validate)
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("120021");
    }

    @Test
    @DisplayName("生产环境启用工作流若处于 IN_MEMORY 模式应阻断启动并抛出 120022")
    void shouldFailFastInProdWhenStorageModeIsInMemory() {
        SolidExtWorkflowProperties props = new SolidExtWorkflowProperties();
        props.setEnabled(true);

        MockEnvironment prodEnv = new MockEnvironment();
        prodEnv.setActiveProfiles("production");
        StaticListableBeanFactory beanFactory = new StaticListableBeanFactory();
        beanFactory.addBean("stringRedisTemplate", mock(StringRedisTemplate.class));
        WorkflowProperties wfProps = new WorkflowProperties();
        wfProps.setStorageMode(WorkflowStorageMode.IN_MEMORY);
        beanFactory.addBean("workflowProperties", wfProps);

        ExtWorkflowProdFailFastGuard guard = new ExtWorkflowProdFailFastGuard(
                props, prodEnv, beanFactory, beanFactory.getBeanProvider(WorkflowProperties.class));

        assertThatThrownBy(guard::validate)
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("120022");
    }

    @Test
    @DisplayName("生产环境具备 StringRedisTemplate 与 MYBATIS_PLUS 模式应正常放行（含 SpEL 开启仅告警）")
    void shouldPassInProdWhenRedisAndMybatisPlusConfigured() {
        SolidExtWorkflowProperties props = new SolidExtWorkflowProperties();
        props.setEnabled(true);

        MockEnvironment prodEnv = new MockEnvironment();
        prodEnv.setActiveProfiles("prod");
        StaticListableBeanFactory beanFactory = new StaticListableBeanFactory();
        beanFactory.addBean("stringRedisTemplate", mock(StringRedisTemplate.class));
        WorkflowProperties wfProps = new WorkflowProperties();
        wfProps.setStorageMode(WorkflowStorageMode.MYBATIS_PLUS);
        wfProps.getCondition().setSpelEnabled(true);
        beanFactory.addBean("workflowProperties", wfProps);

        ExtWorkflowProdFailFastGuard guard = new ExtWorkflowProdFailFastGuard(
                props, prodEnv, beanFactory, beanFactory.getBeanProvider(WorkflowProperties.class));

        assertThatCode(guard::validate).doesNotThrowAnyException();
    }
}
