package io.github.atengk.solid.ext.ai.vo;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.io.Serial;
import java.io.Serializable;
import java.util.Collections;
import java.util.List;

/**
 * 知识库单库命中测试响应视图。
 *
 * @author Ateng
 * @since 2026-12-17
 */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class AiKbSearchTestVO implements Serializable {

    @Serial
    private static final long serialVersionUID = 1L;

    private Long kbId;
    private String kbName;
    private String retrievalMode;
    private Integer activeIndexVersion;
    private Long rerankModelId;
    private Boolean reranked;
    private Long elapsedMs;

    @Builder.Default
    private List<AiKbSearchHitVO> hits = Collections.emptyList();
}
