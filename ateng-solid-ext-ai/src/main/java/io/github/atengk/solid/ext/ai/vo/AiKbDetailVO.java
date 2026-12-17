package io.github.atengk.solid.ext.ai.vo;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.io.Serial;
import java.io.Serializable;
import java.time.LocalDateTime;
import java.util.Collections;
import java.util.List;

/**
 * 知识库详情及向量存储模式容量指标视图对象。
 *
 * @author Ateng
 * @since 2026-12-17
 */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class AiKbDetailVO implements Serializable {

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

    @Builder.Default
    private List<Long> visibilityDeptIds = Collections.emptyList();

    @Builder.Default
    private List<Long> visibilityRoleIds = Collections.emptyList();

    private Long ownerUserId;
    private Integer docCount;
    private Integer chunkCount;
    private String vectorStoreMode;
    private Integer dbMaxChunksPerKb;
    private Integer cachedChunkCount;
    private Integer globalCachedChunkCount;
    private Integer status;
    private Boolean enabled;
    private Integer version;
    private String createBy;
    private LocalDateTime createTime;
    private LocalDateTime updateTime;
}
