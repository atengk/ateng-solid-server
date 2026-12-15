package io.github.atengk.solid.ext.auditdiff.engine;

/**
 * {@code ext-audit-diff} 内部透传控制元数据常量（仅在主线程与异步存储桥接期内使用，不序列化落库）。
 *
 * @author Ateng
 * @since 2026-12-15
 */
public final class AuditDiffInternalKeys {

    /**
     * 目标对象操作瞬间可读名称透传键
     */
    public static final String BIZ_LABEL = "__solidBizLabel";

    /**
     * 目标落库归属租户覆盖标识键
     */
    public static final String TENANT_ID_OVERRIDE = "__solidTenantIdOverride";

    /**
     * 系统参数业务键名称（用于 {@code sys_config} 动态防线遮蔽判定）
     */
    public static final String CONFIG_KEY = "configKey";

    private AuditDiffInternalKeys() {
    }
}
