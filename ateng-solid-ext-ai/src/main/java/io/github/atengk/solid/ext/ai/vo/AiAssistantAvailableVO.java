package io.github.atengk.solid.ext.ai.vo;

import lombok.Builder;
import lombok.Data;

import java.io.Serial;
import java.io.Serializable;
import java.util.List;

/**
 * 智能对话工作台当前用户可用企业助手轻量视图（含开场白引导语与推荐快捷提问芯片）。
 *
 * @author Ateng
 * @since 2026-12-17
 */
@Data
@Builder
public class AiAssistantAvailableVO implements Serializable {

    @Serial
    private static final long serialVersionUID = 1L;

    private Long id;
    private String assistantCode;
    private String assistantName;
    private String description;
    private String icon;
    private Boolean builtIn;
    private Long chatModelId;
    private String chatModelName;
    private String openingMessage;
    private List<String> suggestedQuestions;
    private Integer historyTurns;
}
