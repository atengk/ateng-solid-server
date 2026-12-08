package io.github.atengk.solid.ext.auth.social.auth.support;

import org.springframework.core.env.Environment;
import org.springframework.util.StringUtils;

import java.util.Locale;

/**
 * 生产环境 Profile 激活识别器（覆盖 {@code prod}、{@code production}、{@code prod-*} 及 {@code prod_*} 变体）。
 *
 * @author Ateng
 * @since 2026-12-08
 */
public final class ProdProfileSupport {

    private ProdProfileSupport() {
    }

    /**
     * 判断当前 Spring 环境是否激活任意生产级别 Profile。
     *
     * @param environment 当前运行环境
     * @return 命中生产 Profile 返回 {@code true}
     */
    public static boolean isProdProfileActive(Environment environment) {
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
}
