package io.github.atengk.solid.ext.ai.vo;

import lombok.Builder;
import lombok.Data;

import java.io.Serial;
import java.io.Serializable;
import java.math.BigDecimal;

/**
 * AI 调用租户统计汇总视图。
 *
 * @author Ateng
 * @since 2026-12-17
 */
@Data
@Builder
public class AiAuditSummaryVO implements Serializable {

    @Serial
    private static final long serialVersionUID = 1L;

    private Long tenantId;
    private long totalRequests;
    private long successRequests;
    private long cancelledRequests;
    private long errorRequests;
    private long totalPromptTokens;
    private long totalCompletionTokens;
    private long totalTokens;
    private BigDecimal totalEstimatedCost;
}
