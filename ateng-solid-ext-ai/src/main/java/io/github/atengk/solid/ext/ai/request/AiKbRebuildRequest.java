package io.github.atengk.solid.ext.ai.request;

import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import lombok.Data;

import java.io.Serial;
import java.io.Serializable;

/**
 * 触发知识库异步换模或全量重建索引请求体（写入 {@code index_version + 1} 后原子切换）。
 *
 * @author Ateng
 * @since 2026-12-17
 */
@Data
public class AiKbRebuildRequest implements Serializable {

    @Serial
    private static final long serialVersionUID = 1L;

    /**
     * 目标检索模式（可选；不传沿用当前模式，传 HYBRID 可将 BM25_ONLY 库升级为混合向量库）
     */
    private String targetRetrievalMode;

    /**
     * 目标嵌入模型主键（当目标模式为 HYBRID 时用于更换或锁定新嵌入模型）
     */
    private Long targetEmbeddingModelId;

    /**
     * 可选同步调整重建使用的分段策略
     */
    private String splitterType;

    /**
     * 可选同步调整重建使用的分段大小
     */
    @Min(value = 50, message = "分段大小不能小于 50")
    @Max(value = 4000, message = "分段大小不能超过 4000")
    private Integer chunkSize;

    /**
     * 可选同步调整重建使用的分段重叠大小
     */
    @Min(value = 0, message = "分段重叠大小不能小于 0")
    @Max(value = 2000, message = "分段重叠大小不能超过 2000")
    private Integer chunkOverlap;
}
