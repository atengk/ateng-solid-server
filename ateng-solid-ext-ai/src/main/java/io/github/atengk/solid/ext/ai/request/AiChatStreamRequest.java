package io.github.atengk.solid.ext.ai.request;

import lombok.Data;

import java.io.Serial;
import java.io.Serializable;

/**
 * 智能工作台命名 SSE 流式对话请求体。
 *
 * @author Ateng
 * @since 2026-12-17
 */
@Data
public class AiChatStreamRequest implements Serializable {

    @Serial
    private static final long serialVersionUID = 1L;

    /**
     * 所属个人会话主键（首次提问可空，由服务端自动建会话并在 {@code meta} 首帧回传）
     */
    private Long sessionId;

    /**
     * 目标助手主键（新建会话时生效；可空，默认使用租户内置 {@code default} 助手）
     */
    private Long assistantId;

    /**
     * 用户当前提问正文（常规对话必填；末尾重生成 {@code regenerateMessageId} 非空时可省略并复用原提问）
     */
    private String message;

    /**
     * 末尾助手消息重生成目标消息主键（仅允许重生成当前会话最后一个未替换 ASSISTANT 节点）
     */
    private Long regenerateMessageId;

    /**
     * 当次请求临时切换覆盖的对话模型主键（可空）
     */
    private Long overrideModelId;
}
