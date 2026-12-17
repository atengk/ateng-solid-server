package io.github.atengk.solid.common.spi.ai;

import java.io.Serial;
import java.io.Serializable;

/**
 * RAG 引用溯源条目跨模块纯 Java 视图契约。
 *
 * @param index   行内引用角标序号（从 1 开始）
 * @param kbId    来源知识库主键
 * @param docId   来源文档主键
 * @param docName 来源文档显示名称
 * @param chunkId 命中切片主键
 * @param snippet 截断后的命中切片摘录片段
 * @param score   检索相似度或重排得分
 * @author Ateng
 * @since 2026-12-17
 */
public record AiCitation(
        Integer index,
        Long kbId,
        Long docId,
        String docName,
        Long chunkId,
        String snippet,
        Double score
) implements Serializable {

    @Serial
    private static final long serialVersionUID = 1L;
}
