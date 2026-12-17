package io.github.atengk.solid.ext.ai.vo;

import lombok.Builder;
import lombok.Data;

import java.io.Serial;
import java.io.Serializable;
import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.List;

/**
 * 企业 AI 助手列表项视图。
 *
 * @author Ateng
 * @since 2026-12-17
 */
@Data
@Builder
public class AiAssistantPageItemVO implements Serializable {

    @Serial
    private static final long serialVersionUID = 1L;

    private Long id;
    private Long tenantId;
    private String assistantCode;
    private String assistantName;
    private String description;
    private String icon;
    private Boolean builtIn;
    private Long chatModelId;
    private String chatModelName;
    private String promptCode;
    private String promptVersionLabel;
    private List<Long> kbIds;
    private Long rerankModelId;
    private Integer topK;
    private Integer rerankTopN;
    private BigDecimal minScore;
    private BigDecimal temperature;
    private Integer maxOutputTokens;
    private Integer historyTurns;
    private String visibilityScope;
    private Long ownerUserId;
    private Integer sort;
    private Integer status;
    private LocalDateTime updateTime;
}
