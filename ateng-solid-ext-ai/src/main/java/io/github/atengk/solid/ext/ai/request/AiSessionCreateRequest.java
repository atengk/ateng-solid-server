package io.github.atengk.solid.ext.ai.request;

import jakarta.validation.constraints.Size;
import lombok.Data;

import java.io.Serial;
import java.io.Serializable;

/**
 * 新建强隐私个人对话会话请求体。
 *
 * @author Ateng
 * @since 2026-12-17
 */
@Data
public class AiSessionCreateRequest implements Serializable {

    @Serial
    private static final long serialVersionUID = 1L;

    /**
     * 目标助手主键（为空时自动绑定租户内置通用助手）
     */
    private Long assistantId;

    /**
     * 会话标题（可空，默认新对话）
     */
    @Size(max = 120, message = "会话标题不能超过 120 个字符")
    private String title;

    /**
     * 会话内临时覆盖对话模型主键（可空）
     */
    private Long overrideModelId;
}
