package io.github.atengk.solid.ext.ai.request;

import io.github.atengk.boot.core.model.PageQuery;
import lombok.Data;
import lombok.EqualsAndHashCode;

import java.io.Serial;
import java.time.LocalDateTime;

/**
 * AI 调用永久脱敏审计流水只读分页查询参数。
 *
 * @author Ateng
 * @since 2026-12-17
 */
@Data
@EqualsAndHashCode(callSuper = true)
public class AiAuditLogPageQuery extends PageQuery {

    @Serial
    private static final long serialVersionUID = 1L;

    /**
     * 调用用户主键筛选
     */
    private Long userId;

    /**
     * 调用账号模糊筛选
     */
    private String username;

    /**
     * 调用来源筛选（CHAT_STREAM / SPI_CHAT / SPI_SEARCH / MODEL_TEST / KB_INGEST）
     */
    private String invokeSource;

    /**
     * 模型主键筛选
     */
    private Long modelId;

    /**
     * 模型编码筛选
     */
    private String modelCode;

    /**
     * 状态筛选（SUCCESS / CANCELLED / CLIENT_ABORTED / ERROR）
     */
    private String status;

    /**
     * 起始时间（含）
     */
    private LocalDateTime startTime;

    /**
     * 截止时间（含）
     */
    private LocalDateTime endTime;
}
