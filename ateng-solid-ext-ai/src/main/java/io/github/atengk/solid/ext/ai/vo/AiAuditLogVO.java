package io.github.atengk.solid.ext.ai.vo;

import lombok.Builder;
import lombok.Data;

import java.io.Serial;
import java.io.Serializable;
import java.math.BigDecimal;
import java.time.LocalDateTime;

/**
 * AI 调用永久脱敏只读审计流水列表项视图。
 *
 * @author Ateng
 * @since 2026-12-17
 */
@Data
@Builder
public class AiAuditLogVO implements Serializable {

    @Serial
    private static final long serialVersionUID = 1L;

    private Long id;
    private Long tenantId;
    private String traceId;
    private Long sessionId;
    private Long assistantId;
    private Long userId;
    private String username;
    private String invokeSource;
    private Long modelId;
    private String modelCode;
    private String modelType;
    private String promptSummary;
    private String responseSummary;
    private Integer promptTokens;
    private Integer completionTokens;
    private Integer totalTokens;
    private Boolean estimated;
    private BigDecimal estimatedCost;
    private Long firstTokenMs;
    private Long durationMs;
    private String status;
    private String errorCode;
    private String errorMessage;
    private LocalDateTime createTime;
}
