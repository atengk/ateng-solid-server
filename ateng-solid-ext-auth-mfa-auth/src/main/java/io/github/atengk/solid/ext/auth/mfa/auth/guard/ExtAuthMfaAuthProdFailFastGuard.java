package io.github.atengk.solid.ext.auth.mfa.auth.guard;

import io.github.atengk.boot.mfa.template.MfaTemplate;
import io.github.atengk.solid.ext.auth.mfa.api.properties.SolidExtAuthMfaProperties;
import lombok.RequiredArgsConstructor;
import org.springframework.beans.factory.BeanFactoryUtils;
import org.springframework.beans.factory.ListableBeanFactory;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.SmartInitializingSingleton;
import org.springframework.core.env.Environment;
import org.springframework.util.ClassUtils;
import org.springframework.util.StringUtils;

import java.util.Locale;

/**
 * 生产环境启用 {@code ext-auth-mfa} 时无库认证切片（{@code ext-auth-mfa-auth}）启动期 Fail-Fast 防呆守卫。
 * <p>
 * 在 {@code prod}/{@code production}/{@code prod-*}/{@code prod_*} 环境下强制拦截以下不安全配置或装配：
 * 缺少 {@code StringRedisTemplate}（严禁二阶段挑战在多实例退化为单机内存）、缺少 {@code MfaTemplate}、
 * 签发方标签包含非法字符，或挑战有效时长/重试上限越界。
 * </p>
 *
 * @author Ateng
 * @since 2026-12-11
 */
@RequiredArgsConstructor
public class ExtAuthMfaAuthProdFailFastGuard implements SmartInitializingSingleton {

    private static final String STRING_REDIS_TEMPLATE_CLASS =
            "org.springframework.data.redis.core.StringRedisTemplate";

    private static final int MIN_CHALLENGE_EXPIRE_SECONDS = 60;
    private static final int MAX_CHALLENGE_EXPIRE_SECONDS = 900;
    private static final int MIN_SETUP_EXPIRE_SECONDS = 120;
    private static final int MAX_SETUP_EXPIRE_SECONDS = 1800;
    private static final int MIN_CHALLENGE_MAX_ATTEMPTS = 3;
    private static final int MAX_CHALLENGE_MAX_ATTEMPTS = 10;

    private final SolidExtAuthMfaProperties mfaProperties;
    private final Environment environment;
    private final ListableBeanFactory beanFactory;
    private final ObjectProvider<MfaTemplate> mfaTemplateProvider;

    @Override
    public void afterSingletonsInstantiated() {
        validate();
    }

    /**
     * 执行生产环境认证切片启动期硬阻断巡检（非生产或扩展关闭态自动放行）。
     */
    public void validate() {
        if (!mfaProperties.isEnabled() || !isProdProfileActive(environment)) {
            return;
        }

        // 1. 集群环境下挑战令牌严禁退化为单机内存缓存
        if (!hasStringRedisTemplateBean()) {
            throw new IllegalStateException(
                    "生产环境启用 ext-auth-mfa 时必须装配 StringRedisTemplate，严禁二阶段挑战令牌退化为单机内存存储"
            );
        }

        // 2. 必须存在受管 MfaTemplate（防止 ateng.boot.mfa.enabled 被显式覆写关闭）
        if (mfaTemplateProvider.getIfAvailable() == null) {
            throw new IllegalStateException(
                    "生产环境启用 ext-auth-mfa 时容器必须装配 MfaTemplate（请勿覆盖关闭 ateng.boot.mfa.enabled）"
            );
        }

        // 3. 签发方名称与挑战时间窗/重试上限强约束
        mfaProperties.requireValidIssuer();

        int verifyExpire = mfaProperties.getChallengeExpireSeconds();
        if (verifyExpire < MIN_CHALLENGE_EXPIRE_SECONDS || verifyExpire > MAX_CHALLENGE_EXPIRE_SECONDS) {
            throw new IllegalStateException(
                    "ateng.solid.ext.auth-mfa.challenge-expire-seconds 必须位于 [60, 900] 秒范围内，实际值: " + verifyExpire
            );
        }
        int setupExpire = mfaProperties.getSetupChallengeExpireSeconds();
        if (setupExpire < MIN_SETUP_EXPIRE_SECONDS || setupExpire > MAX_SETUP_EXPIRE_SECONDS) {
            throw new IllegalStateException(
                    "ateng.solid.ext.auth-mfa.setup-challenge-expire-seconds 必须位于 [120, 1800] 秒范围内，实际值: " + setupExpire
            );
        }
        int maxAttempts = mfaProperties.getChallengeMaxAttempts();
        if (maxAttempts < MIN_CHALLENGE_MAX_ATTEMPTS || maxAttempts > MAX_CHALLENGE_MAX_ATTEMPTS) {
            throw new IllegalStateException(
                    "ateng.solid.ext.auth-mfa.challenge-max-attempts 必须位于 [3, 10] 次范围内，实际值: " + maxAttempts
            );
        }
    }

    private boolean hasStringRedisTemplateBean() {
        ClassLoader classLoader = beanFactory != null ? beanFactory.getClass().getClassLoader() : getClass().getClassLoader();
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
