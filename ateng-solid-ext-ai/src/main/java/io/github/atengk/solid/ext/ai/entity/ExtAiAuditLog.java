package io.github.atengk.solid.ext.ai.entity;

import com.baomidou.mybatisplus.annotation.FieldFill;
import com.baomidou.mybatisplus.annotation.TableField;
import com.baomidou.mybatisplus.annotation.TableName;
import io.github.atengk.boot.mybatisplus.entity.BaseIdEntity;
import io.github.atengk.boot.mybatisplus.entity.TenantAware;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;
import lombok.ToString;

import java.io.Serial;
import java.math.BigDecimal;
import java.time.LocalDateTime;

/**
 * AI 调用永久脱敏只读审计流水实体（映射 {@code ext_ai_audit_log}）。
 *
 * @author Ateng
 * @since 2026-12-17
 */
@Getter
@Setter
@NoArgsConstructor
@ToString(callSuper = true, exclude = {"promptSummary", "responseSummary"})
@TableName("ext_ai_audit_log")
public class ExtAiAuditLog extends BaseIdEntity implements TenantAware<Long> {

    @Serial
    private static final long serialVersionUID = 1L;

    /**
     * 所属租户主键
     */
    private Long tenantId;

    /**
     * 链路追踪标识
     */
    private String traceId;

    /**
     * 对话会话主键（非会话调用可空）
     */
    private Long sessionId;

    /**
     * 企业助手主键（非助手调用可空）
     */
    private Long assistantId;

    /**
     * 调用人用户主键
     */
    private Long userId;

    /**
     * 调用账号名称快照
     */
    private String username;

    /**
     * 调用来源（CHAT_STREAM / SPI_CHAT / SPI_SEARCH / MODEL_TEST / KB_INGEST）
     */
    private String invokeSource;

    /**
     * 模型主键（可空）
     */
    private Long modelId;

    /**
     * 模型编码（可空）
     */
    private String modelCode;

    /**
     * 模型类型（可空）
     */
    private String modelType;

    /**
     * PII 脱敏并截断至 256 字以内的输入提示词摘要
     */
    private String promptSummary;

    /**
     * PII 脱敏并截断至 256 字以内的回复摘要
     */
    private String responseSummary;

    /**
     * 输入 Token 数
     */
    private Integer promptTokens;

    /**
     * 输出 Token 数
     */
    private Integer completionTokens;

    /**
     * 总 Token 数
     */
    private Integer totalTokens;

    /**
     * 是否为取消或断线场景的估算用量（0 否，1 是）
     */
    private Integer estimated;

    /**
     * 按模型单价估算费用
     */
    private BigDecimal estimatedCost;

    /**
     * 流式首字延迟（毫秒，非流式可空）
     */
    private Long firstTokenMs;

    /**
     * 总耗时（毫秒）
     */
    private Long durationMs;

    /**
     * 调用结果状态（SUCCESS / CANCELLED / CLIENT_ABORTED / ERROR）
     */
    private String status;

    /**
     * 错误编码
     */
    private String errorCode;

    /**
     * 错误摘要
     */
    private String errorMessage;

    /**
     * 记录创建时间
     */
    @TableField(fill = FieldFill.INSERT)
    private LocalDateTime createTime;
}
