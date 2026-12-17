package io.github.atengk.solid.ext.ai.vo;

import lombok.Builder;
import lombok.Data;

import java.io.Serial;
import java.io.Serializable;
import java.time.LocalDateTime;
import java.util.List;

/**
 * 单线对话历史消息视图。
 *
 * @author Ateng
 * @since 2026-12-17
 */
@Data
@Builder
public class AiMessageVO implements Serializable {

    @Serial
    private static final long serialVersionUID = 1L;

    private Long id;
    private Long sessionId;
    private String role;
    private String content;
    private String reasoningContent;
    private List<AiCitationVO> citations;
    private String status;
    private Long modelId;
    private String modelNameSnapshot;
    private Integer promptTokens;
    private Integer completionTokens;
    private Integer totalTokens;
    private Long durationMs;
    private String traceId;
    private String errorMessage;
    private LocalDateTime createTime;
}
