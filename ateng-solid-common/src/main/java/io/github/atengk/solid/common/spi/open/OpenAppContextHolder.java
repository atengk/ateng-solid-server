package io.github.atengk.solid.common.spi.open;

import java.util.Optional;

/**
 * 基于 {@link ThreadLocal} 的开放应用上下文持有器，由入站认证过滤器在 {@code finally} 块中强制清理。
 *
 * @author Ateng
 * @since 2026-12-12
 */
public final class OpenAppContextHolder {

    private static final ThreadLocal<OpenAppPrincipal> CONTEXT = new ThreadLocal<>();

    private OpenAppContextHolder() {
    }

    /**
     * 绑定当前线程已验权通过的开放应用主体；传入 {@code null} 时等效于 {@link #clear()}。
     *
     * @param principal 开放应用主体（可空）
     */
    public static void set(OpenAppPrincipal principal) {
        if (principal == null) {
            CONTEXT.remove();
            return;
        }
        CONTEXT.set(principal);
    }

    /**
     * 获取当前线程绑定的开放应用主体。
     *
     * @return 开放应用主体，未绑定时返回 {@code null}
     */
    public static OpenAppPrincipal get() {
        return CONTEXT.get();
    }

    /**
     * 以空安全容器形式获取当前线程绑定的开放应用主体。
     *
     * @return 包含开放应用主体的 {@link Optional}
     */
    public static Optional<OpenAppPrincipal> getOptional() {
        return Optional.ofNullable(CONTEXT.get());
    }

    /**
     * 清空当前线程持有的开放应用上下文，防止线程复用导致跨请求污染。
     */
    public static void clear() {
        CONTEXT.remove();
    }
}
