package io.github.atengk.solid.ext.ai.enums;

/**
 * 知识库检索模式枚举（创建时锁定，切换须经异步重建流程；严禁实现 {@code IBaseEnum}）。
 *
 * @author Ateng
 * @since 2026-12-17
 */
public enum AiKbRetrievalMode {

    /**
     * 向量语义 + BM25 关键词混合召回（需绑定有效 EMBEDDING 模型）
     */
    HYBRID,

    /**
     * 纯 BM25 关键词召回（免嵌入模型零成本起步）
     */
    BM25_ONLY
}
