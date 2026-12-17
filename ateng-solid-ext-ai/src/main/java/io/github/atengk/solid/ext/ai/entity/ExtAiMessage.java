package io.github.atengk.solid.ext.ai.entity;

import com.baomidou.mybatisplus.annotation.FieldFill;
import com.baomidou.mybatisplus.annotation.FieldStrategy;
import com.baomidou.mybatisplus.annotation.TableField;
import com.baomidou.mybatisplus.annotation.TableName;
import io.github.atengk.boot.mybatisplus.entity.BaseIdEntity;
import io.github.atengk.boot.mybatisplus.entity.TenantAware;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;
import lombok.ToString;

import java.io.Serial;
import java.time.LocalDateTime;

/**
 * 单线对话消息无软删物理实体（映射 {@code ext_ai_message}）。
 *
 * @author Ateng
 * @since 2026-12-17
 */
@Getter
@Setter
@NoArgsConstructor
@ToString(callSuper = true, exclude = {"content", "reasoningContent", "citationsJson"})
@TableName("ext_ai_message")
public class ExtAiMessage extends BaseIdEntity implements TenantAware<Long> {

    @Serial
    private static final long serialVersionUID = 1L;

    /**
     * 所属租户主键
     */
    private Long tenantId;

    /**
     * 所属会话主键
     */
    private Long sessionId;

    /**
     * 归属用户主键（与会话 user_id 对齐冗余防护）
     */
    private Long userId;

    /**
     * 消息角色（USER / ASSISTANT）
     */
    private String role;

    /**
     * 消息正文
     */
    private String content;

    /**
     * 思考链推理正文（可选）
     */
    @TableField(updateStrategy = FieldStrategy.ALWAYS)
    private String reasoningContent;

    /**
     * RAG 引用溯源 JSON 数组
     */
    @TableField(updateStrategy = FieldStrategy.ALWAYS)
    private String citationsJson;

    /**
     * 消息状态（STREAMING / COMPLETED / CANCELLED / FAILED）
     */
    private String status;

    /**
     * 是否已被末尾重生成替换（0 否，1 是）
     */
    private Integer replaced;

    /**
     * 实际命中对话模型主键
     */
    @TableField(updateStrategy = FieldStrategy.ALWAYS)
    private Long modelId;

    /**
     * 实际命中模型显示名称快照
     */
    @TableField(updateStrategy = FieldStrategy.ALWAYS)
    private String modelNameSnapshot;

    /**
     * 本轮输入消耗 Token 数
     */
    private Integer promptTokens;

    /**
     * 本轮输出消耗 Token 数
     */
    private Integer completionTokens;

    /**
     * 本轮总消耗 Token 数
     */
    private Integer totalTokens;

    /**
     * 本轮响应耗时（毫秒）
     */
    private Long durationMs;

    /**
     * 链路追踪标识
     */
    private String traceId;

    /**
     * 异常错误摘要
     */
    @TableField(updateStrategy = FieldStrategy.ALWAYS)
    private String errorMessage;

    /**
     * 创建时间
     */
    @TableField(fill = FieldFill.INSERT)
    private LocalDateTime createTime;
}
