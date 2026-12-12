package io.github.atengk.solid.ext.screen.guard;

import io.github.atengk.solid.ext.screen.properties.SolidExtScreenProperties;
import lombok.RequiredArgsConstructor;
import org.springframework.beans.factory.BeanFactoryUtils;
import org.springframework.beans.factory.ListableBeanFactory;
import org.springframework.beans.factory.SmartInitializingSingleton;
import org.springframework.core.env.Environment;
import org.springframework.util.ClassUtils;
import org.springframework.util.StringUtils;

import java.util.Locale;

/**
 * 生产环境启用 {@code ext-screen} 与实时推流（{@code realtime-enabled=true}）时的启动期 Fail-Fast 守卫。
 * <p>
 * 在 {@code prod}/{@code production}/{@code prod-*}/{@code prod_*} Profile 下同时开启大屏扩展与 WS 实时通道时，
 * 容器内必须同时存在分布式 {@code StringRedisTemplate} 与 {@code RedissonClient}（确保短票据核销、只读凭证跨节点驱逐、
 * 口令防爆破计数、采样短锁及群组广播不退化为单机内存），缺一即抛出 {@link IllegalStateException} 中止启动。
 * </p>
 *
 * @author Ateng
 * @since 2026-12-12
 */
@RequiredArgsConstructor
public class ExtScreenProdFailFastGuard implements SmartInitializingSingleton {

    private static final String STRING_REDIS_TEMPLATE_CLASS =
            "org.springframework.data.redis.core.StringRedisTemplate";
    private static final String REDISSON_CLIENT_CLASS =
            "org.redisson.api.RedissonClient";

    private final SolidExtScreenProperties screenProperties;
    private final Environment environment;
    private final ListableBeanFactory beanFactory;

    @Override
    public void afterSingletonsInstantiated() {
        validate();
    }

    /**
     * 执行生产环境大屏实时通道分布式 Redis / Redisson 前置依赖巡检（非生产或未开启实时推流自动放行）。
     */
    public void validate() {
        if (!screenProperties.isEnabled()
                || !screenProperties.isRealtimeEnabled()
                || !isProdProfileActive(environment)) {
            return;
        }
        if (!hasBeanOfType(STRING_REDIS_TEMPLATE_CLASS)) {
            throw new IllegalStateException(
                    "生产环境启用 ext-screen 实时通道时必须装配 StringRedisTemplate，严禁退化为单机内存状态"
            );
        }
        if (!hasBeanOfType(REDISSON_CLIENT_CLASS)) {
            throw new IllegalStateException(
                    "生产环境启用 ext-screen 实时通道时必须装配 RedissonClient，严禁缺失分布式群组广播与单点采样短锁"
            );
        }
    }

    private boolean hasBeanOfType(String className) {
        ClassLoader classLoader = beanFactory != null
                ? beanFactory.getClass().getClassLoader()
                : getClass().getClassLoader();
        if (!ClassUtils.isPresent(className, classLoader) || beanFactory == null) {
            return false;
        }
        try {
            Class<?> targetClass = ClassUtils.forName(className, classLoader);
            return BeanFactoryUtils.beanNamesForTypeIncludingAncestors(beanFactory, targetClass).length > 0;
        } catch (ClassNotFoundException ex) {
            return false;
        }
    }

    private static boolean isProdProfileActive(Environment env) {
        if (env == null) {
            return false;
        }
        for (String profile : env.getActiveProfiles()) {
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
}
