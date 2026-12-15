package io.github.atengk.solid.ext.auditdiff.vo;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.io.Serial;
import java.io.Serializable;
import java.util.Collections;
import java.util.List;

/**
 * 按追踪号聚合查询的变更审计详情列表响应对象。
 *
 * @author Ateng
 * @since 2026-12-15
 */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class AuditDiffTraceListVO implements Serializable {

    @Serial
    private static final long serialVersionUID = 1L;

    /**
     * 检索的链路追踪标识
     */
    private String traceId;

    /**
     * 当前工作租户下该追踪标识关联的变更记录总数
     */
    private long totalCount;

    /**
     * 返回记录是否因超出 {@code limit} 而发生截断（即 {@code totalCount > records.size()}）
     */
    private boolean truncated;

    /**
     * 按发生时间升序返回的前 {@code limit} 条变更详情
     */
    @Builder.Default
    private List<AuditDiffDetailVO> records = Collections.emptyList();
}
