package io.github.atengk.solid.ext.ai.vo;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.io.Serial;
import java.io.Serializable;

/**
 * 助手配置等下游界面消费的可见知识库轻量下拉选项视图（含检索模式与向量维度快照）。
 *
 * @author Ateng
 * @since 2026-12-17
 */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class AiKbOptionVO implements Serializable {

    @Serial
    private static final long serialVersionUID = 1L;

    private Long id;
    private String kbCode;
    private String kbName;
    private String retrievalMode;
    private Long embeddingModelId;
    private Integer embeddingDimension;
    private String visibilityScope;
    private Integer docCount;
    private Integer chunkCount;
}
