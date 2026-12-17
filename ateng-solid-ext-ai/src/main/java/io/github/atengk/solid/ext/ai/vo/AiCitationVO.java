package io.github.atengk.solid.ext.ai.vo;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.io.Serial;
import java.io.Serializable;

/**
 * 对话消息中 RAG 引用溯源视图（片段摘录截断 300 字以内）。
 *
 * @author Ateng
 * @since 2026-12-17
 */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class AiCitationVO implements Serializable {

    @Serial
    private static final long serialVersionUID = 1L;

    private Integer index;
    private Long kbId;
    private String kbName;
    private Long docId;
    private String docName;
    private Long chunkId;
    private String snippet;
    private Double score;
}
