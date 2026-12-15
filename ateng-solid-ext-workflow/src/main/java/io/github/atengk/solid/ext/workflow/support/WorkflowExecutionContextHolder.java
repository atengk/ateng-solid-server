package io.github.atengk.solid.ext.workflow.support;

import java.util.function.Supplier;

/**
 * 工作流执行期间的线程级工作租户与操作人显式覆盖上下文持有者。
 * <p>
 * 供 {@code RemoteWorkflowService} 及后台调度任务显式定界 {@code tenantId} 与 {@code operatorUserId}，
 * 并通过 {@code finally} 严格复位防止线程池线程污染。
 * </p>
 *
 * @author Ateng
 * @since 2026-12-15
 */
public final class WorkflowExecutionContextHolder {

    private static final ThreadLocal<ExecutionScope> SCOPE_HOLDER = new ThreadLocal<>();

    private WorkflowExecutionContextHolder() {
    }

    /**
     * 在显式定界的工作租户与操作人上下文中执行带返回值操作，退出时自动还原先前上下文。
     *
     * @param tenantId       显式工作租户主键（可空）
     * @param operatorUserId 显式操作人用户主键（可空）
     * @param supplier       业务执行逻辑
     * @param <T>            返回值类型
     * @return 业务执行结果
     */
    public static <T> T runWith(Long tenantId, Long operatorUserId, Supplier<T> supplier) {
        ExecutionScope previous = SCOPE_HOLDER.get();
        SCOPE_HOLDER.set(new ExecutionScope(tenantId, operatorUserId));
        try {
            return supplier.get();
        } finally {
            if (previous == null) {
                SCOPE_HOLDER.remove();
            } else {
                SCOPE_HOLDER.set(previous);
            }
        }
    }

    /**
     * 获取当前线程显式覆盖的租户主键。
     *
     * @return 租户主键（未显式设置时返回 {@code null}）
     */
    public static Long getTenantId() {
        ExecutionScope scope = SCOPE_HOLDER.get();
        return scope != null ? scope.tenantId() : null;
    }

    /**
     * 获取当前线程显式覆盖的操作人用户主键。
     *
     * @return 操作人用户主键（未显式设置时返回 {@code null}）
     */
    public static Long getOperatorUserId() {
        ExecutionScope scope = SCOPE_HOLDER.get();
        return scope != null ? scope.operatorUserId() : null;
    }

    private record ExecutionScope(Long tenantId, Long operatorUserId) {
    }
}
