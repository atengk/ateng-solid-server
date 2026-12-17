package io.github.atengk.solid.ext.ai.vo;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.io.Serial;
import java.io.Serializable;
import java.time.LocalDateTime;

/**
 * 知识切片检视与在线微调视图对象。
 *
 * @author Ateng
 * @since 2026-12-17
 */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class AiKbChunkVO implements Serializable {

    @Serial
    private static final long serialVersionUID = 1L;

    private Long id;
    private Long kbId;
    private Long docId;
    private Integer indexVersion;
    private Integer chunkNo;
    private String content;
    private Integer tokenCount;
    private Integer embeddingDimension;
    private Boolean hasVector;
    private String metadataJson;
    private Boolean enabled;
    private LocalDateTime createTime;
    private LocalDateTime updateTime;
}
