package io.github.atengk.solid.ext.ai.vo;

import lombok.Builder;
import lombok.Data;

import java.io.Serial;
import java.io.Serializable;
import java.time.LocalDateTime;

/**
 * 强隐私个人对话会话视图。
 *
 * @author Ateng
 * @since 2026-12-17
 */
@Data
@Builder
public class AiSessionVO implements Serializable {

    @Serial
    private static final long serialVersionUID = 1L;

    private Long id;
    private Long tenantId;
    private Long userId;
    private Long assistantId;
    private String assistantName;
    private String title;
    private Long overrideModelId;
    private Integer messageCount;
    private Boolean pinned;
    private LocalDateTime lastMessageTime;
    private LocalDateTime createTime;
}
