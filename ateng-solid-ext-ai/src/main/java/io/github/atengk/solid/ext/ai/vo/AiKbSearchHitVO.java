package io.github.atengk.solid.ext.ai.vo;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.io.Serial;
import java.io.Serializable;
import java.util.Collections;
import java.util.Map;

/**
 * 知识库检索命中切片明细视图。
 *
 * @author Ateng
 * @since 2026-12-17
 */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class AiKbSearchHitVO implements Serializable {

    @Serial
    private static final long serialVersionUID = 1L;

    private Long kbId;
    private String kbName;
    private Long docId;
    private String docName;
    private Long chunkId;
    private Integer chunkNo;
    private Integer indexVersion;
    private String content;
    private Double score;
    private Double vectorScore;
    private Double bm25Score;
    private Double rrfScore;
    private Double rerankScore;

    @Builder.Default
    private Map<String, Object> metadata = Collections.emptyMap();
}
