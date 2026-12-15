package io.github.atengk.solid.ext.workflow.guard;

import io.github.atengk.boot.workflow.enums.WorkflowStorageMode;
import io.github.atengk.boot.workflow.properties.WorkflowProperties;
import io.github.atengk.solid.ext.workflow.api.properties.SolidExtWorkflowProperties;
import io.github.atengk.solid.ext.workflow.api.result.ExtWorkflowResultCode;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.BeanFactoryUtils;
import org.springframework.beans.factory.ListableBeanFactory;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.SmartInitializingSingleton;
import org.springframework.core.env.Environment;
import org.springframework.util.ClassUtils;
import org.springframework.util.StringUtils;

import java.util.Locale;

/**
 * 生产环境启用 {@code ext-workflow} 扩展启动期 Fail-Fast 防呆守卫。
 * <p>
 * 当 {@code ateng.solid.ext.workflow.enabled=true} 且处于 {@code prod} / {@code production} /
 * {@code prod-*} / {@code prod_*} Profile 时，强硬校验分布式 {@code StringRedisTemplate} 存在性
 * （防多实例下退化为单机锁产生会签/并行网关汇聚竞态）及 {@code MYBATIS_PLUS} 持久仓储模式；
 * 若显式启用 {@code ateng.boot.workflow.condition.spel-enabled=true} 则打印高危告警而不阻断启动。
 * </p>
 *
 * @author Ateng
 * @since 2026-12-15
 */
@Slf4j
@RequiredArgsConstructor
public class ExtWorkflowProdFailFastGuard implements SmartInitializingSingleton {

    private static final String STRING_REDIS_TEMPLATE_CLASS =
            "org.springframework.data.redis.core.StringRedisTemplate";
    private static final String BOOT_STORAGE_MODE_PROPERTY = "ateng.boot.workflow.storage-mode";
    private static final String BOOT_SPEL_ENABLED_PROPERTY = "ateng.boot.workflow.condition.spel-enabled";

    private final SolidExtWorkflowProperties extProperties;
    private final Environment environment;
    private final ListableBeanFactory beanFactory;
    private final ObjectProvider<WorkflowProperties> workflowPropertiesProvider;

    @Override
    public void afterSingletonsInstantiated() {
        validate();
    }

    /**
     * 执行生产环境工作流基线巡检（扩展关闭态直接放行；非生产 Profile 仅在显式开启 SpEL 时告警）。
     */
    public void validate() {
        if (extProperties == null || !extProperties.isEnabled()) {
            return;
        }
        boolean spelEnabled = resolveSpelEnabled();
        if (spelEnabled) {
            log.warn("工作流安全告警：当前已显式启用 ateng.boot.workflow.condition.spel-enabled=true，"
                    + "请严格确保仅由受信任管理员编写只读分支表达式并优先使用结构化条件树 DSL");
        }
        if (!isProductionProfile(environment)) {
            return;
        }

        // 1. 生产环境必须具备 StringRedisTemplate，严禁并发锁与附件上传会话退化为单机内存实现
        if (!hasStringRedisTemplateBean()) {
            throw new IllegalStateException(
                    "[" + ExtWorkflowResultCode.PROD_REDIS_REQUIRED.getCode() + "] "
                            + ExtWorkflowResultCode.PROD_REDIS_REQUIRED.getMsg()
            );
        }

        // 2. 生产环境必须处于 MYBATIS_PLUS 持久化仓储模式，严禁退化为 IN_MEMORY
        WorkflowStorageMode storageMode = resolveStorageMode();
        if (storageMode != WorkflowStorageMode.MYBATIS_PLUS) {
            throw new IllegalStateException(
                    "[" + ExtWorkflowResultCode.PROD_STORAGE_MODE_INVALID.getCode() + "] "
                            + ExtWorkflowResultCode.PROD_STORAGE_MODE_INVALID.getMsg()
                            + "，当前值: " + storageMode
            );
        }
    }

    /**
     * 判断当前运行环境是否处于生产 Profile。
     *
     * @param environment Spring 环境对象
     * @return 生产环境返回 {@code true}
     */
    public static boolean isProductionProfile(Environment environment) {
        if (environment == null) {
            return false;
        }
        for (String profile : environment.getActiveProfiles()) {
            if (!StringUtils.hasText(profile)) {
                continue;
            }
            String lower = profile.trim().toLowerCase(Locale.ROOT);
            if ("prod".equals(lower)
                    || "production".equals(lower)
                    || lower.startsWith("prod-")
                    || lower.startsWith("prod_")) {
                return true;
            }
        }
        return false;
    }

    private WorkflowStorageMode resolveStorageMode() {
        WorkflowProperties props = workflowPropertiesProvider != null ? workflowPropertiesProvider.getIfAvailable() : null;
        if (props != null && props.getStorageMode() != null) {
            return props.getStorageMode();
        }
        if (environment != null) {
            String raw = environment.getProperty(BOOT_STORAGE_MODE_PROPERTY);
            if (StringUtils.hasText(raw)) {
                return WorkflowStorageMode.fromCode(raw);
            }
        }
        return WorkflowStorageMode.AUTO;
    }

    private boolean resolveSpelEnabled() {
        WorkflowProperties props = workflowPropertiesProvider != null ? workflowPropertiesProvider.getIfAvailable() : null;
        if (props != null && props.getCondition() != null) {
            return props.getCondition().isSpelEnabled();
        }
        if (environment != null) {
            return Boolean.TRUE.equals(environment.getProperty(BOOT_SPEL_ENABLED_PROPERTY, Boolean.class, Boolean.FALSE));
        }
        return false;
    }

    private boolean hasStringRedisTemplateBean() {
        if (beanFactory == null) {
            return false;
        }
        ClassLoader classLoader = ExtWorkflowProdFailFastGuard.class.getClassLoader();
        if (!ClassUtils.isPresent(STRING_REDIS_TEMPLATE_CLASS, classLoader)) {
            return false;
        }
        Class<?> redisTemplateClass = ClassUtils.resolveClassName(STRING_REDIS_TEMPLATE_CLASS, classLoader);
        return BeanFactoryUtils.beanNamesForTypeIncludingAncestors(
                beanFactory, redisTemplateClass, true, false).length > 0;
    }
}
