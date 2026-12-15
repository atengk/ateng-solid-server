package io.github.atengk.solid.ext.auditdiff.properties;

import lombok.Data;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.util.StringUtils;

import java.util.LinkedHashSet;
import java.util.Set;

/**
 * {@code ext-audit-diff} 字段级数据变更 Diff 审计扩展强类型配置属性。
 *
 * @author Ateng
 * @since 2026-12-15
 */
@Data
@ConfigurationProperties(prefix = "ateng.solid.ext.audit-diff")
public class SolidExtAuditDiffProperties {

    /**
     * 允许配置与查询的按 TraceId 最大拉取条数硬上限
     */
    public static final int MAX_ALLOWED_TRACE_QUERY_LIMIT = 100;

    /**
     * 默认单页或默认按 TraceId 返回条数上限
     */
    public static final int DEFAULT_TRACE_QUERY_LIMIT = 20;

    /**
     * 扩展总开关（默认关闭；自动推导联动 {@code ateng.boot.audit-diff.enabled}）
     */
    private boolean enabled = false;

    /**
     * 审计流水留存天数（{@code <= 0} 表示永久保留并关闭自动物理清理）
     */
    private int retentionDays = 180;

    /**
     * 每日低峰物理清理定时表达式（默认每日凌晨 03:50）
     */
    private String cleanupCron = "0 50 3 * * ?";

    /**
     * 按 {@code traceId} 详情聚合查询硬上限（允许范围 {@code 1 ~ 100}，默认 {@code 50}）
     */
    private int maxTraceQueryLimit = 50;

    /**
     * 除内置 {@code sys.user.initPassword} 与敏感词尾外额外强制遮蔽的系统参数键清单（忽略大小写）
     */
    private Set<String> redactedConfigKeys = new LinkedHashSet<>();

    /**
     * 返回夹逼在 {@code [1, 100]} 内的有效 Trace 查询条数硬上限。
     *
     * @return 安全的 Trace 查询硬上限
     */
    public int effectiveMaxTraceQueryLimit() {
        return Math.max(1, Math.min(maxTraceQueryLimit, MAX_ALLOWED_TRACE_QUERY_LIMIT));
    }

    /**
     * 启动期边界合法性校验，非法配置立即阻断启动。
     */
    public void validateBounds() {
        if (maxTraceQueryLimit < 1 || maxTraceQueryLimit > MAX_ALLOWED_TRACE_QUERY_LIMIT) {
            throw new IllegalStateException(
                    "ateng.solid.ext.audit-diff.max-trace-query-limit 必须处于 1~100 之间，当前值: "
                            + maxTraceQueryLimit
            );
        }
        if (!StringUtils.hasText(cleanupCron)) {
            throw new IllegalStateException("ateng.solid.ext.audit-diff.cleanup-cron 不能为空");
        }
    }
}
