package io.github.atengk.solid.ext.auditdiff.engine;

import org.springframework.util.StringUtils;

import java.util.function.Supplier;

/**
 * 系统参数动态遮蔽线程上下文持有器，在主线程同步字段比对期安全透传 {@code configKey} 并在 {@code finally} 中严格清理。
 *
 * @author Ateng
 * @since 2026-12-15
 */
public final class AuditDiffRedactorContext {

    private static final ThreadLocal<String> CONFIG_KEY_HOLDER = new ThreadLocal<>();

    private AuditDiffRedactorContext() {
    }

    /**
     * 获取当前线程绑定的系统参数键名。
     *
     * @return 系统参数键名，未绑定时返回 {@code null}
     */
    public static String getConfigKey() {
        return CONFIG_KEY_HOLDER.get();
    }

    /**
     * 在指定 {@code configKey} 作用域内执行动作，并在退出时无条件恢复或清理线程变量。
     *
     * @param configKey 系统参数键名（可为空）
     * @param supplier  带返回值执行体
     * @param <T>       返回值类型
     * @return 执行结果
     */
    public static <T> T runWithConfigKey(String configKey, Supplier<T> supplier) {
        String previous = CONFIG_KEY_HOLDER.get();
        if (StringUtils.hasText(configKey)) {
            CONFIG_KEY_HOLDER.set(configKey.trim());
        } else {
            CONFIG_KEY_HOLDER.remove();
        }
        try {
            return supplier.get();
        } finally {
            if (previous != null) {
                CONFIG_KEY_HOLDER.set(previous);
            } else {
                CONFIG_KEY_HOLDER.remove();
            }
        }
    }
}
