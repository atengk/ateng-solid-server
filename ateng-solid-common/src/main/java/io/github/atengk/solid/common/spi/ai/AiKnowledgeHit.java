package io.github.atengk.solid.common.spi.ai;

import java.io.Serial;
import java.io.Serializable;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * 知识库单条召回命中切片视图。
 *
 * @param kbId     所属知识库主键
 * @param kbCode   所属知识库编码
 * @param docId    所属文档主键
 * @param docName  所属文档名称
 * @param chunkId  切片主键
 * @param content  切片正文内容
 * @param score    融合或重排后的相关性得分
 * @param metadata 切片附加元数据字典（不可为 {@code null}）
 * @author Ateng
 * @since 2026-12-17
 */
public record AiKnowledgeHit(
        Long kbId,
        String kbCode,
        Long docId,
        String docName,
        Long chunkId,
        String content,
        Double score,
        Map<String, Object> metadata
) implements Serializable {

    @Serial
    private static final long serialVersionUID = 1L;

    /**
     * 对附加元数据映射执行不可变防御拷贝，确保空输入时返回空映射。
     */
    public AiKnowledgeHit {
        metadata = metadata == null || metadata.isEmpty()
                ? Collections.emptyMap()
                : Collections.unmodifiableMap(new LinkedHashMap<>(metadata));
    }
}
