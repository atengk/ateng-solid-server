package io.github.atengk.solid.ext.ai.request;

import lombok.Data;

import java.io.Serial;
import java.io.Serializable;
import java.time.LocalDateTime;

/**
 * AI 调用统计汇总查询参数。
 *
 * @author Ateng
 * @since 2026-12-17
 */
@Data
public class AiAuditSummaryQuery implements Serializable {

    @Serial
    private static final long serialVersionUID = 1L;

    /**
     * 调用用户主键筛选
     */
    private Long userId;

    /**
     * 模型主键筛选
     */
    private Long modelId;

    /**
     * 调用来源筛选
     */
    private String invokeSource;

    /**
     * 起始时间（含）
     */
    private LocalDateTime startTime;

    /**
     * 截止时间（含）
     */
    private LocalDateTime endTime;
}
