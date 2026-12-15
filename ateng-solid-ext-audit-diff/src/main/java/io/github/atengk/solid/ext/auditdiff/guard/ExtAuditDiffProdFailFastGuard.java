package io.github.atengk.solid.ext.auditdiff.guard;

import io.github.atengk.solid.ext.auditdiff.properties.SolidExtAuditDiffProperties;
import lombok.RequiredArgsConstructor;
import org.springframework.beans.factory.BeanFactoryUtils;
import org.springframework.beans.factory.ListableBeanFactory;
import org.springframework.beans.factory.SmartInitializingSingleton;
import org.springframework.core.env.Environment;
import org.springframework.util.ClassUtils;
import org.springframework.util.StringUtils;

import java.util.Locale;

/**
 * 生产环境启用 {@code ext-audit-diff} 扩展启动期按需 {@code Fail-Fast} 防呆守卫。
 * <p>
 * 核心变更写入与只读查询全程零 Redis 依赖；仅当处于生产 Profile（{@code prod}、{@code production}、
 * {@code prod-*}、{@code prod_*}）且启用了定期清理（{@code retention-days > 0}）时，校验容器中必须存在
 * {@code StringRedisTemplate} Bean 以保障分布式清理防重入，若 {@code retention-days <= 0}（永久保留/离线归档）
 * 则允许零 Redis 启动。
 * </p>
 *
 * @author Ateng
 * @since 2026-12-15
 */
@RequiredArgsConstructor
public class ExtAuditDiffProdFailFastGuard implements SmartInitializingSingleton {

    private static final String STRING_REDIS_TEMPLATE_CLASS =
            "org.springframework.data.redis.core.StringRedisTemplate";

    private final SolidExtAuditDiffProperties properties;
    private final Environment environment;
    private final ListableBeanFactory beanFactory;

    @Override
    public void afterSingletonsInstantiated() {
        validate();
    }

    /**
     * 执行字段级变更审计生产期按需配置与清理分布式锁基础设施巡检。
     */
    public void validate() {
        if (properties == null || !properties.isEnabled()) {
            return;
        }
        properties.validateBounds();
        if (!isProductionProfile(environment)) {
            return;
        }
        if (properties.getRetentionDays() > 0 && !hasStringRedisTemplateBean()) {
            throw new IllegalStateException(
                    "生产环境启用 ext-audit-diff 且开启自动定期清理（retention-days="
                            + properties.getRetentionDays()
                            + "）时必须装配 StringRedisTemplate 支撑分布式清理锁；如无 Redis 请将 retention-days 设为 0"
            );
        }
    }

    /**
     * 判断当前激活 Profile 是否属于生产环境。
     *
     * @param environment Spring 环境对象
     * @return 命中生产标识返回 {@code true}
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

    private boolean hasStringRedisTemplateBean() {
        ClassLoader classLoader = beanFactory != null
                ? beanFactory.getClass().getClassLoader()
                : getClass().getClassLoader();
        if (!ClassUtils.isPresent(STRING_REDIS_TEMPLATE_CLASS, classLoader) || beanFactory == null) {
            return false;
        }
        try {
            Class<?> redisClass = ClassUtils.forName(STRING_REDIS_TEMPLATE_CLASS, classLoader);
            return BeanFactoryUtils.beanNamesForTypeIncludingAncestors(beanFactory, redisClass).length > 0;
        } catch (ClassNotFoundException ex) {
            return false;
        }
    }
}
