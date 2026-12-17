package io.github.atengk.solid.ext.ai.vo;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.io.Serial;
import java.io.Serializable;
import java.time.LocalDateTime;

/**
 * 知识库分页列表视图对象。
 *
 * @author Ateng
 * @since 2026-12-17
 */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class AiKbPageItemVO implements Serializable {

    @Serial
    private static final long serialVersionUID = 1L;

    private Long id;
    private Long tenantId;
    private String kbCode;
    private String kbName;
    private String description;
    private String retrievalMode;
    private Long embeddingModelId;
    private String embeddingModelName;
    private Integer embeddingDimension;
    private String splitterType;
    private Integer chunkSize;
    private Integer chunkOverlap;
    private Integer activeIndexVersion;
    private Integer rebuildingIndexVersion;
    private String rebuildStatus;
    private String visibilityScope;
    private Long ownerUserId;
    private Integer docCount;
    private Integer chunkCount;
    private Integer status;
    private Boolean enabled;
    private LocalDateTime createTime;
    private LocalDateTime updateTime;
}
